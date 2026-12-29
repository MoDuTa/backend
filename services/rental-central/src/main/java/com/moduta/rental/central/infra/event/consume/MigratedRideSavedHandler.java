package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.central.application.history.RecordMigratedRide;
import com.moduta.rental.central.domain.history.MigratedRide;
import com.moduta.rental.central.infra.event.consume.dto.MigratedRideSavedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-12 이관 대여 저장을 받아 F-RNT-34 중앙 이용 내역 반영(3단계)을 부른다. */
@Component
@RequiredArgsConstructor
public class MigratedRideSavedHandler {

    private static final EventType<MigratedRideSavedPayload> TYPE =
            new EventType<>("EV-RNT-12", 1, MigratedRideSavedPayload.class);

    private final EventProcessor events;
    private final RecordMigratedRide recordMigratedRide;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'migrated-ride-saved')}")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> recordMigratedRide.execute(toRide(new PayloadFields(event), payload)));
    }

    private static MigratedRide toRide(PayloadFields fields, MigratedRideSavedPayload payload) {
        String historyId = fields.require(payload.getHistoryId(), "historyId");
        return MigratedRide.builder()
                .historyId(historyId)
                .tenantId(fields.requireTenantOf(historyId))
                .userId(fields.require(payload.getUserId(), "userId"))
                .bikeNo(fields.require(payload.getBikeNo(), "bikeNo"))
                .startedAt(fields.require(payload.getStartedAt(), "startedAt"))
                .endedAt(fields.require(payload.getEndedAt(), "endedAt"))
                .rentStationId(fields.require(payload.getRentStationId(), "rentStationId"))
                .returnStationId(fields.require(payload.getReturnStationId(), "returnStationId"))
                .endReason(fields.require(payload.getEndReason(), "endReason"))
                .legacyFee(payload.getLegacyFee())
                .legacyFeeUnit(payload.getLegacyFeeUnit())
                .build();
    }
}
