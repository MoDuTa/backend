package com.moduta.rental.regional.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.regional.application.copy.ApplyPolicyChange;
import com.moduta.rental.regional.application.copy.ApplyPolicyChange.Outcome;
import com.moduta.rental.regional.application.copy.RestorePolicyCopy;
import com.moduta.rental.regional.domain.copy.PolicyChange;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.infra.event.consume.dto.LocalPolicyCanceledPayload;
import com.moduta.rental.regional.infra.event.consume.dto.LocalPolicyChangedPayload;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-POL-01 정책 버전 전달과 EV-POL-03 예약 취소를 받아 F-RNT-26 사본 갱신·대조를 부른다. 두 이벤트가 한 토픽으로 온다. */
@Component
@RequiredArgsConstructor
public class LocalPolicyChangedHandler {

    private static final EventType<LocalPolicyChangedPayload> CHANGED =
            new EventType<>("EV-POL-01", 1, LocalPolicyChangedPayload.class);
    private static final EventType<LocalPolicyCanceledPayload> CANCELED =
            new EventType<>("EV-POL-03", 1, LocalPolicyCanceledPayload.class);

    private final EventProcessor events;
    private final ApplyPolicyChange applyPolicyChange;
    private final RestorePolicyCopy restorePolicyCopy;

    /**
     * 앞의 변경이 빠졌으면 이벤트 처리 트랜잭션을 끝낸 뒤 원본의 전체를 받는다. 받지 못하면 예외가 나가 이벤트를 다시 받는다.
     *
     * <p>전체를 받은 뒤 한 번 더 반영해, 원본의 답이 이 이벤트보다 앞선 때도 놓치지 않는다.
     */
    @KafkaListener(topics = "central.policy.local-policy-changed")
    public void handle(EventEnvelope event) {
        if (apply(event) == Outcome.MISSING_BEFORE) {
            restorePolicyCopy.execute();
            if (apply(event) == Outcome.MISSING_BEFORE) {
                throw new IllegalStateException("원본의 답이 받은 변경보다 오래돼 다시 받습니다: " + event.eventId());
            }
        }
    }

    private Outcome apply(EventEnvelope event) {
        if (event.is(CANCELED)) {
            return process(
                    event,
                    CANCELED,
                    payload -> PayloadReader.read(
                            event,
                            payload.getTenantId(),
                            tenantId -> PolicyChange.cancel(payload.getChangeNo(), payload.getVersionId())));
        }
        return process(
                event,
                CHANGED,
                payload -> PayloadReader.read(
                        event, payload.getTenantId(), tenantId -> PolicyChange.deliver(toVersion(payload))));
    }

    private <T> Outcome process(EventEnvelope event, EventType<T> type, Function<T, PolicyChange> convert) {
        // 다른 지자체의 이벤트면 처리하지 않고 끝나 처음 값이 남는다
        Outcome[] outcome = {Outcome.IGNORED};
        events.process(event, type, payload -> outcome[0] = applyPolicyChange.execute(convert.apply(payload)));
        return outcome[0];
    }

    private static PolicyVersion toVersion(LocalPolicyChangedPayload payload) {
        return PolicyVersion.of(
                payload.getVersionId(),
                payload.getChangeNo(),
                payload.getEffectiveAt(),
                payload.getChargeUnitMinutes(),
                payload.getUnitFee(),
                payload.getGraceMinutes(),
                payload.getFeeCap(),
                payload.getTheftHours(),
                payload.getLossHours());
    }
}
