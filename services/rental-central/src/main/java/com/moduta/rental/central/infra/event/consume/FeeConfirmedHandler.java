package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.central.application.history.RecordRideFee;
import com.moduta.rental.central.domain.history.RideFee;
import com.moduta.rental.central.infra.event.consume.dto.FeeConfirmedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-02 요금 확정·정정을 받아 F-RNT-34 중앙 이용 내역 반영(2단계)을 부른다. */
@Component
@RequiredArgsConstructor
public class FeeConfirmedHandler {

    private static final EventType<FeeConfirmedPayload> TYPE =
            new EventType<>("EV-RNT-02", 1, FeeConfirmedPayload.class);

    private final EventProcessor events;
    private final RecordRideFee recordRideFee;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'fee-confirmed')}")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> recordRideFee.execute(toFee(new PayloadFields(event), payload)));
    }

    private static RideFee toFee(PayloadFields fields, FeeConfirmedPayload payload) {
        String rentalId = fields.require(payload.getRentalId(), "rentalId");
        return RideFee.builder()
                .rideId(rentalId)
                .tenantId(fields.requireTenantOf(rentalId))
                .feeRevision(fields.requireAtLeast(payload.getFeeRevision(), 1, "feeRevision"))
                .amount(fields.requireAtLeast(payload.getAmount(), 0, "amount"))
                .endedAt(fields.require(payload.getEndedAt(), "endedAt"))
                .returnStationId(payload.getReturnStationId())
                .endReason(fields.require(payload.getEndReason(), "endReason"))
                .build();
    }
}
