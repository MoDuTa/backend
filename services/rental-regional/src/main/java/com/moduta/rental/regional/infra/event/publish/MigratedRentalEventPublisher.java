package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.MigratedRentalEventPort;
import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.infra.event.publish.dto.MigratedRideSavedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class MigratedRentalEventPublisher implements MigratedRentalEventPort {

    private static final EventType<MigratedRideSavedPayload> TYPE =
            new EventType<>("EV-RNT-12", 1, MigratedRideSavedPayload.class);

    private final Outbox outbox;

    @Override
    public void publishSaved(MigratedRental rental, String userId) {
        MigratedRideSavedPayload payload = MigratedRideSavedPayload.builder()
                .historyId(rental.getHistoryId())
                .userId(userId)
                .bikeNo(rental.getBikeNo())
                .rentStationId(rental.getRentStationId())
                .returnStationId(rental.getReturnStationId())
                .startedAt(KoreanTime.of(rental.getStartedAt().toInstant()))
                .endedAt(KoreanTime.of(rental.getEndedAt().toInstant()))
                .endReason(rental.getEndReason().name())
                .legacyFee(rental.getLegacyFee())
                .legacyFeeUnit(rental.getLegacyFeeUnit())
                .build();
        outbox.add(OutboxEvent.of(TYPE, "migrated-ride-saved", userId, payload)
                .withOccurredAt(rental.getSavedAt().toInstant()));
    }
}
