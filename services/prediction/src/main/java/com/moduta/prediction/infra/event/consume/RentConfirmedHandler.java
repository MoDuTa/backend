package com.moduta.prediction.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.prediction.application.collect.RecordUsage;
import com.moduta.prediction.domain.usage.UsageEvent;
import com.moduta.prediction.domain.usage.UsageType;
import com.moduta.prediction.infra.event.consume.dto.RentConfirmedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-01 대여 확정을 받아 F-PRD-03 재고·이용 기록 남기기를 부른다. */
@Component
@RequiredArgsConstructor
public class RentConfirmedHandler {

    private static final EventType<RentConfirmedPayload> TYPE =
            new EventType<>("EV-RNT-01", 1, RentConfirmedPayload.class);

    private final EventProcessor events;
    private final RecordUsage recordUsage;

    @KafkaListener(topics = "#{@regionTopics.of('rental','rent-confirmed')}")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> recordUsage.execute(PayloadReader.read(
                        event,
                        tenantId -> UsageEvent.of(
                                tenantId,
                                payload.getRentalId(),
                                UsageType.RENT,
                                payload.getRentStationId(),
                                payload.getStartedAt()))));
    }
}
