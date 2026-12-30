package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.application.port.FeeEventPort;
import com.moduta.rental.regional.application.port.RentEventPort;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.CorrectionCause;
import com.moduta.rental.regional.domain.rental.FeeConfirmation;
import com.moduta.rental.regional.domain.rental.FeeItems;
import com.moduta.rental.regional.domain.rental.FirstFee;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalEnd;
import com.moduta.rental.regional.domain.rental.RentalEndRecordRepository;
import com.moduta.rental.regional.domain.rental.RentalFeeRepository;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.RideEnd;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 대여를 끝내고(S3) 끝난 대여를 정정한다(S4). 요금과 이벤트를 부르는 쪽의 트랜잭션에서 함께 남긴다.
 *
 * <p>부르기 전에 대여를 잠그고 읽는다({@link RentalRepository#findForUpdate}). 자전거의 이용 상태와 재고, 이용자 알림은 종료 사유마다 달라 부르는 쪽이 정한다.
 */
@Component
@RequiredArgsConstructor
public class RideEnding {

    /** billing의 처리 결과를 기다리는 시간. 지나면 같은 내용으로 다시 보낸다(D-RNT-113) */
    private static final Duration RESEND_AFTER = Duration.ofMinutes(10);

    private final RentalRepository rentals;
    private final RentalFeeRepository fees;
    private final RentalEndRecordRepository endRecords;
    private final RentRequestRepository rentRequests;
    private final AnomalyRepository anomalies;
    private final FeeEventPort feeEvents;
    private final RentEventPort rentEvents;

    /**
     * 이용 중이거나 연체인 대여를 끝낸다.
     *
     * @return 확정 요금. 고정한 요금 항목이 없으면 확정만 미루고 비워 돌려준다(S3 E1)
     */
    public Optional<Integer> end(Rental rental, RideEnd end, OffsetDateTime now) {
        String rentalId = rental.rentalId();
        @Nullable FeeItems items = rental.feeItems();
        if (rentals.endIfOpen(rentalId, end, items != null) == 0) {
            throw new IllegalStateException("잠근 대여가 이미 끝났습니다: " + rentalId);
        }
        endRecords.insert(rental, end, now);
        @Nullable Integer amount = null;
        if (items == null) {
            anomalies.insertIfAbsent(Anomaly.once(
                    AnomalyType.NO_FEE_ITEMS,
                    rental.bikeNo(),
                    end.returnStationId(),
                    rentalId,
                    Map.of("endReason", end.reason().name(), "endedAt", end.endedAt()),
                    now));
        } else {
            amount = confirmFee(rental, items, end, FirstFee.REVISION, null, now);
        }
        @Nullable String userId = rental.userId();
        if (userId != null) {
            int slotSeq = rentRequests.find(rentalId).orElseThrow().slotSeq();
            rentEvents.publishRentalEnded(userId, new RentalEnd(rentalId, end.endedAt(), amount), slotSeq, now);
            rentEvents.publishRideEnded(rental, userId, end, false, now);
        }
        return Optional.ofNullable(amount);
    }

    /** 끝난 대여의 종료 값을 바꾸고 다음 차수로 요금을 다시 확정한다. 요금 미확정이면 첫 확정 때 바뀐 값으로 계산한다. */
    public void correct(Rental rental, RideEnd end, CorrectionCause cause, OffsetDateTime now) {
        if (rentals.correctIfUnchanged(rental, end) == 0) {
            throw new IllegalStateException("잠근 대여의 종료 값이 바뀌었습니다: " + rental.rentalId());
        }
        if (rental.feeRevision() > 0) {
            confirmFee(rental, Objects.requireNonNull(rental.feeItems()), end, rental.feeRevision() + 1, cause, now);
        }
    }

    /** 도난 전환을 반납으로 바꿨다고 대여 종료를 한 번 더 알린다. 회원 번호를 지운 대여는 알리지 않는다(D-RNT-102·184). */
    public void resendAsReturned(Rental rental, RideEnd end, OffsetDateTime now) {
        @Nullable String userId = rental.userId();
        if (userId != null && endRecords.markResentIfFirst(rental.rentalId(), now) == 1) {
            rentEvents.publishRideEnded(rental, userId, end, true, now);
        }
    }

    private int confirmFee(
            Rental rental,
            FeeItems items,
            RideEnd end,
            int revision,
            @Nullable CorrectionCause cause,
            OffsetDateTime now) {
        int amount = rental.isNoCharge() ? 0 : items.calculate(rental.dueAt(), end.endedAt());
        FeeConfirmation fee = new FeeConfirmation(
                rental.rentalId(),
                rental.userId(),
                rental.passId(),
                revision,
                amount,
                end.reason().name(),
                rental.startedAt(),
                end.endedAt(),
                end.returnStationId(),
                rental.isNoCharge(),
                cause == null ? null : cause.name(),
                items.policyVersion(),
                now);
        fees.insert(fee, now.plus(RESEND_AFTER));
        feeEvents.publishConfirmed(fee);
        return amount;
    }
}
