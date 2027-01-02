package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.BikeRestrictionEventPort;
import com.moduta.rental.regional.domain.bike.PendingRestriction;
import com.moduta.rental.regional.domain.bike.UsageRestriction;
import com.moduta.rental.regional.infra.event.publish.dto.BikeRestrictionRequestedPayload;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class BikeRestrictionEventPublisher implements BikeRestrictionEventPort {

    private static final EventType<BikeRestrictionRequestedPayload> TYPE =
            new EventType<>("EV-RNT-10", 1, BikeRestrictionRequestedPayload.class);

    private final Outbox outbox;

    @Override
    public void requestSet(UsageRestriction restriction, OffsetDateTime requestedAt) {
        publish(
                BikeRestrictionRequestedPayload.builder()
                        .bikeNo(restriction.bikeNo())
                        .reasonType(restriction.reasonType())
                        .action("SET")
                        .setSeq(restriction.setSeq())
                        .basisId(restriction.basisId())
                        .occurredAt(KoreanTime.of(restriction.occurredAt().toInstant()))
                        .build(),
                requestedAt);
    }

    @Override
    public void requestAgain(PendingRestriction restriction, OffsetDateTime resentAt) {
        publish(
                BikeRestrictionRequestedPayload.builder()
                        .bikeNo(restriction.bikeNo())
                        .reasonType(restriction.reasonType())
                        .action(restriction.isClear() ? "CLEAR" : "SET")
                        .setSeq(restriction.setSeq())
                        .basisId(restriction.basisId())
                        .occurredAt(KoreanTime.of(restriction.occurredAt().toInstant()))
                        .build(),
                resentAt);
    }

    @Override
    public void requestLteFaultClear(String bikeNo, long setSeq, OffsetDateTime requestedAt) {
        requestClear(bikeNo, "LTE_FAULT", setSeq, null, requestedAt);
    }

    @Override
    public void requestUnrecoveredClear(String bikeNo, long setSeq, String basisId, OffsetDateTime requestedAt) {
        requestClear(bikeNo, "UNRECOVERED", setSeq, basisId, requestedAt);
    }

    private void requestClear(
            String bikeNo, String reasonType, long setSeq, @Nullable String basisId, OffsetDateTime requestedAt) {
        BikeRestrictionRequestedPayload payload = BikeRestrictionRequestedPayload.builder()
                .bikeNo(bikeNo)
                .reasonType(reasonType)
                .action("CLEAR")
                .setSeq(setSeq)
                .basisId(basisId)
                .occurredAt(KoreanTime.of(requestedAt.toInstant()))
                .build();
        publish(payload, requestedAt);
    }

    private void publish(BikeRestrictionRequestedPayload payload, OffsetDateTime requestedAt) {
        outbox.add(OutboxEvent.of(TYPE, "bike-restriction-requested", payload.getBikeNo(), payload)
                .withOccurredAt(requestedAt.toInstant()));
    }
}
