package com.moduta.notification.infra.event.consume.intake;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.notification.application.intake.*;
import com.moduta.notification.config.intake.IntakeTopics;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.*;
import org.springframework.stereotype.Component;

/** F-NTF-04 계정 이벤트에 따른 푸시 등록 정리. 첫 거래가 끝난 후에만 공통 처리 완료 거래를 시작한다(D-NTF-53). */
@Component
@RequiredArgsConstructor
public class AccountCleanupHandler {
    private final IntakeTopics topics;
    private final EventProcessor events;
    private final BlockRegistration block;
    private final RemoveRegistration remove;

    @KafkaListener(topics = {IntakeTopics.SESSION, IntakeTopics.WITHDRAWAL})
    public void handle(@Payload EventEnvelope event, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        var route = topics.resolve(topic, event, true);
        var command = BlockRegistration.Target.from(event);
        block.execute(command, event.eventId());
        events.process(event, route.type(), payload -> remove.execute(command));
    }
}
