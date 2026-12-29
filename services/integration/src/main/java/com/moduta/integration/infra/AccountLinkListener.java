package com.moduta.integration.infra;

import com.moduta.common.event.*;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.integration.application.*;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-ITG-09 회원 연결 통지 수신 */
@Component
@RequiredArgsConstructor
public class AccountLinkListener {
    private final EventProcessor events;
    private final AssetPermission permission;
    private final AccountLink link;
    private final SignupMismatch mismatch;

    @KafkaListener(
            topics =
                    "central.account.first-login-completed-region-#{@deploymentNames.tenantId().orElseThrow().value()}",
            groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(
            EventEnvelope event,
            @org.springframework.messaging.handler.annotation.Header(
                            org.springframework.kafka.support.KafkaHeaders.RECEIVED_TOPIC)
                    String topic,
            @org.springframework.messaging.handler.annotation.Header(
                            value = org.springframework.kafka.support.KafkaHeaders.RECEIVED_KEY,
                            required = false)
                    @org.jspecify.annotations.Nullable
                    String key) {
        if (!permission.region().equals(event.tenantId())
                || !topic.equals("central.account.first-login-completed-region-" + permission.region())) return;
        if (event.schemaVersion() != 1) throw new IllegalArgumentException("이관 통지 버전");
        for (String code : java.util.List.of("EV-ACC-12", "EV-ACC-13", "EV-ACC-14")) {
            var type = new EventType<>(code, 1, JsonNode.class);
            if (event.is(type)) {
                if (code.equals("EV-ACC-14")) {
                    var payload = event.payload();
                    if (!(permission.region() + ":"
                                            + payload.path("accountRequestId").asString(""))
                                    .equals(key)
                            || !event.occurredAt()
                                    .isEqual(java.time.OffsetDateTime.parse(
                                            payload.path("heldAt").asString(""))))
                        throw new IllegalArgumentException("가입 보류 통지 범위");
                    var apply = mismatch.prepare(payload);
                    events.process(event, type, data -> apply.run());
                } else events.process(event, type, data -> link.execute(code, data));
                return;
            }
        }
        throw new IllegalArgumentException("이관 통지 유형");
    }
}
