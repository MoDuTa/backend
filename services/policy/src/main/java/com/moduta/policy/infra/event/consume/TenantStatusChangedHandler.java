package com.moduta.policy.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.policy.application.operating.ApplyTenantStatus;
import com.moduta.policy.application.operating.ApplyTenantStatus.Change;
import com.moduta.policy.application.operating.ApplyTenantStatus.Mode;
import com.moduta.policy.application.operating.ReconcileTenant;
import com.moduta.policy.infra.client.TenantStatusCache;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-POL-16 지자체 변경 반영과 정기 대조. EV-TNT-02의 적용 확정만 현재 상태를 바꾼다. */
@Component
@RequiredArgsConstructor
public class TenantStatusChangedHandler {
    private static final EventType<JsonNode> CHANGED = new EventType<>("EV-TNT-02", 1, JsonNode.class);
    private final EventProcessor events;
    private final ApplyTenantStatus apply;
    private final ReconcileTenant reconcile;

    @KafkaListener(topics = "central.tenant.status-changed")
    public void handle(EventEnvelope event) {
        var change = change(event.tenantId(), event.payload());
        try {
            events.process(event, CHANGED, payload -> apply.execute(change, Mode.RECONCILE));
        } catch (UnreadableEventException invalid) {
            throw invalid;
        } catch (RuntimeException failure) {
            // 취소와 발행 대기가 함께 롤백된 뒤에도 실제 종료 사실은 별도 트랜잭션으로 남긴다.
            if (change.status() == TenantStatus.ENDED) apply.execute(change, Mode.KEEP_END);
            throw failure;
        }
        // 불완전한 종료도 먼저 보류 상태로 커밋한다. HTTP 조회는 이벤트 트랜잭션 밖에서 한다.
        if (change.status() == TenantStatus.ENDED && change.endedAt() == null) {
            reconcile.execute(change.id(), ReconcileTenant.Trigger.EVENT);
        }
    }

    private static Change change(@Nullable String envelopeId, JsonNode p) {
        String id = p.path("tenantId").asString("");
        String type = p.path("changeType").asString("");
        if (!p.path("tenantId").isString()
                || !id.matches("(?!000)[0-9]{3}")
                || !id.equals(envelopeId)
                || !Set.of("SCHEDULE", "REPLACE", "CANCEL", "APPLY").contains(type)) throw invalid();
        TenantStatus status;
        try {
            status = TenantStatus.valueOf(p.path("operationStatus").asString(""));
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        boolean applied = type.equals("APPLY");
        long latest = number(p.path("changeNo"));
        long current = number(p.path("appliedNo"));
        if (applied && status == TenantStatus.ENDED && incomplete(p)) {
            // 대조가 끝나기 전에는 누락된 적용 번호를 변경 번호로 대체하지 않는다.
            if (current != latest) return new Change(id, 0, 0, status, null, null);
            return new Change(id, latest, current, status, null, null);
        }
        if (latest == 0
                || current == 0
                || (applied ? current != latest : current >= latest)
                || instant(p.path("appliedAt")) == null
                || !TenantStatusCache.consistent(status, p.path("flags"), false)) throw invalid();
        if ((status == TenantStatus.ENDED && !applied) || (status != TenantStatus.ENDED && p.hasNonNull("endedAt")))
            throw invalid();
        Instant schedule = null;
        if (p.hasNonNull("reservation")) {
            var reservation = p.path("reservation");
            long no = number(reservation.path("reservationNo"));
            String target = reservation.path("targetStatus").asString("");
            var at = instant(reservation.path("effectiveAt"));
            if (type.equals("CANCEL")
                    || status == TenantStatus.ENDED
                    || no == 0
                    || at == null
                    || (applied ? no >= latest : no != latest)) throw invalid();
            if (target.equals("ENDED")) schedule = at;
            else if (!target.equals("PAUSED") || applied) throw invalid();
        } else if (!applied && !type.equals("CANCEL")) throw invalid();
        return new Change(id, latest, current, applied ? status : null, schedule, instant(p.path("endedAt")));
    }

    private static boolean incomplete(JsonNode p) {
        // 취소 기준은 endedAt이다. Tenant 계약은 두 시각의 일치를 요구하지 않는다.
        return instant(p.path("endedAt")) == null
                || instant(p.path("appliedAt")) == null
                || number(p.path("appliedNo")) == 0
                || number(p.path("changeNo")) == 0
                || number(p.path("appliedNo")) != number(p.path("changeNo"));
    }

    private static long number(JsonNode value) {
        return value.isIntegralNumber()
                        && value.canConvertToLong()
                        && value.asLong() > 0
                        && value.asLong() <= 9007199254740991L
                ? value.asLong()
                : 0;
    }

    private static @Nullable Instant instant(JsonNode value) {
        try {
            return value.isString() ? OffsetDateTime.parse(value.asString()).toInstant() : null;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static UnreadableEventException invalid() {
        return new UnreadableEventException("EV-TNT-02 지자체 상태 변경 정보가 올바르지 않습니다");
    }
}
