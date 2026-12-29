package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.BikeRestrictionEventPort;
import com.moduta.rental.regional.domain.bike.UsageRestriction;
import com.moduta.rental.regional.infra.event.publish.dto.BikeRestrictionRequestedPayload;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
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
    public void requestLteFaultClear(String bikeNo, long setSeq, OffsetDateTime requestedAt) {
        BikeRestrictionRequestedPayload payload = BikeRestrictionRequestedPayload.builder()
                .bikeNo(bikeNo)
                .reasonType("LTE_FAULT")
                .action("CLEAR")
                .setSeq(setSeq)
                .occurredAt(KoreanTime.of(requestedAt.toInstant()))
                .build();
        publish(payload, requestedAt);
    }

    private void publish(BikeRestrictionRequestedPayload payload, OffsetDateTime requestedAt) {
        outbox.add(OutboxEvent.of(TYPE, "bike-restriction-requested", payload.getBikeNo(), payload)
                .withOccurredAt(requestedAt.toInstant()));
    }
}
