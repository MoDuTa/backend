package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.RentEventPort;
import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalEnd;
import com.moduta.rental.regional.domain.rental.RideEnd;
import com.moduta.rental.regional.domain.rental.StartedRental;
import com.moduta.rental.regional.infra.event.publish.dto.PassMarkReleasedPayload;
import com.moduta.rental.regional.infra.event.publish.dto.RentConfirmedPayload;
import com.moduta.rental.regional.infra.event.publish.dto.RideEndedPayload;
import com.moduta.rental.regional.infra.event.publish.dto.UserSlotReleasedPayload;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RentEventPublisher implements RentEventPort {

    private static final EventType<RentConfirmedPayload> CONFIRMED =
            new EventType<>("EV-RNT-01", 1, RentConfirmedPayload.class);
    private static final EventType<RideEndedPayload> RIDE_ENDED =
            new EventType<>("EV-RNT-03", 1, RideEndedPayload.class);
    private static final EventType<PassMarkReleasedPayload> PASS_MARK_RELEASED =
            new EventType<>("EV-RNT-08", 1, PassMarkReleasedPayload.class);
    private static final EventType<UserSlotReleasedPayload> SLOT_RELEASED =
            new EventType<>("EV-RNT-11", 1, UserSlotReleasedPayload.class);

    private final Outbox outbox;

    @Override
    public void publishConfirmed(StartedRental rental, String userId) {
        RentConfirmedPayload payload = RentConfirmedPayload.builder()
                .rentalId(rental.rentalId())
                .rentRequestId(rental.rentalId())
                .userId(userId)
                .passId(rental.passId())
                .bikeNo(rental.bikeNo())
                .rentStationId(rental.rentStationId())
                .startedAt(KoreanTime.of(rental.startedAt().toInstant()))
                .dueAt(KoreanTime.of(rental.dueAt().toInstant()))
                .build();
        outbox.add(OutboxEvent.of(CONFIRMED, "rent-confirmed", rental.rentalId(), payload));
    }

    @Override
    public void publishRideEnded(Rental rental, String userId, RideEnd end, boolean isCorrection, OffsetDateTime now) {
        RideEndedPayload payload = RideEndedPayload.builder()
                .rentalId(rental.rentalId())
                .userId(userId)
                .bikeNo(rental.bikeNo())
                .startedAt(KoreanTime.of(rental.startedAt().toInstant()))
                .rentStationId(rental.rentStationId())
                .dueAt(KoreanTime.of(rental.dueAt().toInstant()))
                .endedAt(KoreanTime.of(end.endedAt().toInstant()))
                .returnStationId(end.returnStationId())
                .endReason(end.reason().name())
                .lateReturn(end.isLateReturn())
                .noCharge(rental.isNoCharge())
                .correction(isCorrection)
                .build();
        outbox.add(OutboxEvent.of(RIDE_ENDED, "ride-ended", rental.rentalId(), payload)
                .withOccurredAt(now.toInstant()));
    }

    @Override
    public void publishPassMarkReleased(RentRequest request, FailReason reason, OffsetDateTime now) {
        PassMarkReleasedPayload payload = PassMarkReleasedPayload.builder()
                .rentRequestId(request.rentRequestId())
                .passId(request.passId())
                .userId(request.userId())
                .failReason(reason.name())
                .build();
        outbox.add(OutboxEvent.of(PASS_MARK_RELEASED, "pass-mark-released", request.rentRequestId(), payload)
                .withOccurredAt(now.toInstant()));
    }

    @Override
    public void publishSlotReleased(
            String userId, String rentRequestId, ReleaseReason reason, int slotSeq, OffsetDateTime now) {
        UserSlotReleasedPayload payload = UserSlotReleasedPayload.builder()
                .userId(userId)
                .rentRequestId(rentRequestId)
                .releaseReason(reason.name())
                .slotSeq(slotSeq)
                .releasedAt(KoreanTime.of(now.toInstant()))
                .build();
        outbox.add(OutboxEvent.of(SLOT_RELEASED, "user-slot-released", userId, payload)
                .withOccurredAt(now.toInstant()));
    }

    @Override
    public void publishRentalEnded(String userId, RentalEnd end, int slotSeq, OffsetDateTime now) {
        @Nullable Integer amount = end.firstFeeAmount();
        UserSlotReleasedPayload payload = UserSlotReleasedPayload.builder()
                .userId(userId)
                .rentRequestId(end.rentalId())
                .releaseReason("RENTAL_ENDED")
                .slotSeq(slotSeq)
                .feeRevision(amount == null ? null : 1)
                .feeAmount(amount)
                .releasedAt(KoreanTime.of(now.toInstant()))
                .build();
        outbox.add(OutboxEvent.of(SLOT_RELEASED, "user-slot-released", userId, payload)
                .withOccurredAt(now.toInstant()));
    }
}
