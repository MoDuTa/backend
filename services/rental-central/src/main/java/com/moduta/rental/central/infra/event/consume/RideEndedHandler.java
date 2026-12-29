package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.central.application.history.RecordRideEnd;
import com.moduta.rental.central.domain.history.EndedRide;
import com.moduta.rental.central.infra.event.consume.dto.RideEndedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-03 대여 종료를 받아 F-RNT-34 중앙 이용 내역 반영(1단계)을 부른다. */
@Component
@RequiredArgsConstructor
public class RideEndedHandler {

    private static final EventType<RideEndedPayload> TYPE = new EventType<>("EV-RNT-03", 1, RideEndedPayload.class);

    private final EventProcessor events;
    private final RecordRideEnd recordRideEnd;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'ride-ended')}")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> {
            PayloadFields fields = new PayloadFields(event);
            EndedRide ride = toRide(fields, payload);
            // 정정은 최초 종료보다 먼저 와도 내역을 만들지 않는다. 바뀐 내용은 EV-RNT-02가 반영한다(D-RNT-102)
            if (!fields.require(payload.getIsCorrection(), "isCorrection")) {
                recordRideEnd.execute(ride);
            }
        });
    }

    private static EndedRide toRide(PayloadFields fields, RideEndedPayload payload) {
        String rentalId = fields.require(payload.getRentalId(), "rentalId");
        return EndedRide.builder()
                .rideId(rentalId)
                .tenantId(fields.requireTenantOf(rentalId))
                .userId(fields.require(payload.getUserId(), "userId"))
                .bikeNo(fields.require(payload.getBikeNo(), "bikeNo"))
                .startedAt(fields.require(payload.getStartedAt(), "startedAt"))
                .dueAt(fields.require(payload.getDueAt(), "dueAt"))
                .endedAt(fields.require(payload.getEndedAt(), "endedAt"))
                .rentStationId(fields.require(payload.getRentStationId(), "rentStationId"))
                .returnStationId(payload.getReturnStationId())
                .endReason(fields.require(payload.getEndReason(), "endReason"))
                .build();
    }
}
