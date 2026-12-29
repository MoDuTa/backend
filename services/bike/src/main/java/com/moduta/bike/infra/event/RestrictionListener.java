package com.moduta.bike.infra.event;

import com.moduta.bike.application.ApplyRestriction;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.*;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-BIK-06 점검·단말 확인 사유 적용. */
@Component
@RequiredArgsConstructor
public class RestrictionListener {
    private final DeploymentNames names;

    private final ApplyRestriction apply;

    @KafkaListener(
            topics = "#{@regionTopics.of('rental','bike-restriction-requested')}",
            groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(EventEnvelope event) {
        if (!names.tenantId().orElseThrow().value().equals(event.tenantId())) return;
        // F-BIK-06 동일 이벤트의 동일 순번도 현재 사본을 다시 발행한다. 트랜잭션은 ApplyRestriction이 소유한다.
        if (!event.is(new EventType<>("EV-RNT-10", 1, JsonNode.class)) || event.schemaVersion() != 1)
            throw new org.springframework.messaging.converter.MessageConversionException("EV-RNT-10 버전 오류");
        try {
            apply.execute(event.payload());
        } catch (IllegalArgumentException | java.time.DateTimeException ex) {
            throw new org.springframework.messaging.converter.MessageConversionException("EV-RNT-10 형식 오류", ex);
        }
    }
}
