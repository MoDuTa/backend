package com.moduta.policy.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.policy.application.consent.BlockWithdrawnConsent;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-POL-15 탈퇴 회원 이력 정리와 만료 파기. 공통 EV-ACC-04 탈퇴 확정만 받는다. */
@Component
@RequiredArgsConstructor
public class WithdrawalConfirmedHandler {
    private static final EventType<JsonNode> CONFIRMED = new EventType<>("EV-ACC-04", 1, JsonNode.class);
    private final EventProcessor events;
    private final BlockWithdrawnConsent block;

    // 모든 Pod가 withdrawal_block을 읽는 판으로 바뀐 뒤에만 수신을 켠다.
    @KafkaListener(
            topics = "central.account.withdrawal-confirmed",
            autoStartup = "#{${moduta.policy.withdrawal.enabled:false} && ${spring.kafka.listener.auto-startup:true}}")
    public void handle(EventEnvelope event) {
        events.process(event, CONFIRMED, payload -> {
            var member = payload.path("userId");
            var request = payload.path("withdrawalRequestId");
            var at = payload.path("confirmedAt");
            if (event.tenantId() != null
                    || payload.has("accountRequestIds")
                    || !validId(member)
                    || !validId(request)
                    || !at.isString()) {
                throw new UnreadableEventException("EV-ACC-04 공통 탈퇴 확정 형식 오류");
            }
            OffsetDateTime confirmedAt;
            try {
                confirmedAt = OffsetDateTime.parse(at.asString());
            } catch (DateTimeParseException e) {
                throw new UnreadableEventException("EV-ACC-04 최초 확정 시각 오류");
            }
            block.execute(member.asString(), request.asString(), confirmedAt);
        });
    }

    private static boolean validId(JsonNode id) {
        return id.isString() && !id.asString().isBlank() && id.asString().length() <= 40;
    }
}
