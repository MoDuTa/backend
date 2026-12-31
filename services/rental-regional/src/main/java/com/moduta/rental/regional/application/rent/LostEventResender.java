package com.moduta.rental.regional.application.rent;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.application.port.FeeEventPort;
import com.moduta.rental.regional.application.port.RentEventPort;
import com.moduta.rental.regional.application.port.RentEventPort.ReleaseReason;
import com.moduta.rental.regional.application.rent.dto.ResendStatus;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.FeeConfirmation;
import com.moduta.rental.regional.domain.rental.RentalEnd;
import com.moduta.rental.regional.domain.rental.RentalFeeRepository;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 유실됐을 수 있는 자리 해제와 요금 확정을 조건이 맞을 때만 다시 보낸다(D-RNT-132·134). 이 지역에서 막힌 이용자의 재시도와 중앙 rental의 요청이 함께
 * 써서, 어느 쪽으로 와도 같은 대여는 1분에 한 번만 보낸다.
 *
 * <p>스케줄이 다시 보낼 시각({@code rental_fee.next_send_at})은 바꾸지 않는다(D-RNT-232). 부르는 쪽의 트랜잭션에서 부른다.
 */
@Component
@RequiredArgsConstructor
class LostEventResender {

    /** 끝난 직후에는 아직 오는 중일 수 있어 기다리고, 같은 대여는 이 간격으로 한 번만 보낸다. */
    private static final Duration INTERVAL = Duration.ofMinutes(1);

    private final RentRequestRepository requests;
    private final RentalRepository rentals;
    private final RentalFeeRepository fees;
    private final RentOutcomes outcomes;
    private final RentEventPort rentEvents;
    private final FeeEventPort feeEvents;
    private final DatabaseTime databaseTime;

    /** 조건이 맞으면 다시 보낸다. 이 지역에 그 이용자의 대여 요청이 없으면 비어 있다. */
    Optional<ResendStatus> resend(String userId, BlockReason reason, String rentRequestId) {
        return switch (reason) {
            case SLOT ->
                requests.findForUpdate(rentRequestId)
                        .filter(request -> request.isOwnedBy(userId))
                        .map(request -> resendRelease(request, userId));
            case FEE_PENDING ->
                requests.find(rentRequestId)
                        .filter(request -> request.isOwnedBy(userId))
                        .map(request -> resendFee(request.rentRequestId()));
        };
    }

    private ResendStatus resendRelease(RentRequest request, String userId) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        return switch (request.status()) {
            // 신고로 비운 자리는 끝난 시각이 없어 바로 다시 보낸다
            case PENDING_UNLOCK ->
                request.isReleasedByReport()
                        ? resendRelease(request, ReleaseReason.REPORT_RELEASED, now)
                        : ResendStatus.NOT_ELIGIBLE;
            case FAILED ->
                isSettled(request.decidedAt(), now)
                        ? resendRelease(request, ReleaseReason.REQUEST_FAILED, now)
                        : ResendStatus.NOT_ELIGIBLE;
            case CONFIRMED -> resendRentalEnd(request, userId, now);
        };
    }

    private ResendStatus resendRelease(RentRequest request, ReleaseReason reason, OffsetDateTime now) {
        if (!takeReleaseTurn(request, now)) {
            return ResendStatus.THROTTLED;
        }
        outcomes.releaseSlot(request, reason, now);
        return ResendStatus.RESENT;
    }

    private ResendStatus resendRentalEnd(RentRequest request, String userId, OffsetDateTime now) {
        Optional<RentalEnd> end = rentals.findEnd(request.rentRequestId());
        if (end.isEmpty() || !isSettled(end.get().endedAt(), now)) {
            return ResendStatus.NOT_ELIGIBLE;
        }
        if (!takeReleaseTurn(request, now)) {
            return ResendStatus.THROTTLED;
        }
        rentEvents.publishRentalEnded(userId, end.get(), request.slotSeq(), now);
        return ResendStatus.RESENT;
    }

    private ResendStatus resendFee(String rentalId) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<FeeConfirmation> fee = fees.findResendable(rentalId);
        if (fee.isEmpty() || !isSettled(fee.get().confirmedAt(), now)) {
            return ResendStatus.NOT_ELIGIBLE;
        }
        if (fees.markResentIfDue(rentalId, now, now.minus(INTERVAL)) == 0) {
            return ResendStatus.THROTTLED;
        }
        feeEvents.publishConfirmed(fee.get());
        return ResendStatus.RESENT;
    }

    private boolean takeReleaseTurn(RentRequest request, OffsetDateTime now) {
        return requests.markReleaseResentIfDue(request.rentRequestId(), now, now.minus(INTERVAL)) == 1;
    }

    private static boolean isSettled(@Nullable OffsetDateTime endedAt, OffsetDateTime now) {
        return endedAt != null && !endedAt.isAfter(now.minus(INTERVAL));
    }
}
