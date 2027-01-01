package com.moduta.notification.infra.event.consume.intake;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.notification.application.intake.ReceiveAlert;
import com.moduta.notification.config.intake.IntakeTopics;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.*;
import org.springframework.stereotype.Component;

/** F-NTF-03 알림 저장 및 전송. 계정 상태 통지와 일반 알림·운영 경보만 받는다. */
@Component
@RequiredArgsConstructor
public class AlertHandler {
    private final IntakeTopics topics;
    private final EventProcessor events;
    private final ReceiveAlert receive;

    @KafkaListener(topics = "#{@intakeTopics.alerts()}")
    public void handle(@Payload EventEnvelope event, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        var route = topics.resolve(topic, event, false);
        events.process(
                event,
                route.type(),
                payload -> receive.execute(
                        route.source(), route.type().code(), event.tenantId(), event.occurredAt(), payload));
    }
}
