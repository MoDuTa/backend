package com.moduta.prediction.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.prediction.application.collect.RecordRelocationDone;
import com.moduta.prediction.domain.relocation.RelocationDone;
import com.moduta.prediction.infra.event.consume.dto.RelocationCompletedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-FOP-01 재배치 작업 완료를 받아 F-PRD-03 재고·이용 기록 남기기를 부른다. */
@Component
@RequiredArgsConstructor
public class RelocationCompletedHandler {

    private static final EventType<RelocationCompletedPayload> TYPE =
            new EventType<>("EV-FOP-01", 1, RelocationCompletedPayload.class);

    private final EventProcessor events;
    private final RecordRelocationDone recordRelocationDone;

    @KafkaListener(topics = "#{@regionTopics.of('field-ops','relocation-completed')}")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> recordRelocationDone.execute(PayloadReader.read(
                        event,
                        payload.getTenantId(),
                        tenantId -> RelocationDone.of(
                                tenantId,
                                payload.getVisitId(),
                                payload.getStationId(),
                                payload.getCompletedAt(),
                                payload.getDeployedQty(),
                                payload.getCollectedQty()))));
    }
}
