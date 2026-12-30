package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.central.application.fee.RecordFeeApplied;
import com.moduta.rental.central.domain.fee.ChargeResult;
import com.moduta.rental.central.infra.event.consume.dto.ChargeProcessedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-BIL-01 요금 처리 결과를 받아 F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 6)을 부른다. */
@Component
@RequiredArgsConstructor
public class ChargeProcessedHandler {

    private static final EventType<ChargeProcessedPayload> TYPE =
            new EventType<>("EV-BIL-01", 1, ChargeProcessedPayload.class);

    private final EventProcessor events;
    private final RecordFeeApplied recordFeeApplied;

    @KafkaListener(topics = "central.billing.charge-processed")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> {
            PayloadFields fields = new PayloadFields(event);
            String rentalId = fields.require(payload.getRentalId(), "rentalId");
            String tenantId = fields.requireTenantOf(rentalId);
            int revision = fields.requireAtLeast(payload.getRevision(), 1, "revision");
            // 최종 거절은 막기를 풀지도 걸지도 않는다(D-RNT-74)
            if (fields.require(payload.getResult(), "result") == ChargeResult.APPLIED) {
                recordFeeApplied.execute(rentalId, tenantId, revision);
            }
        });
    }
}
