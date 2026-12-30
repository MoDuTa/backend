package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.port.BikeRestrictionEventPort;
import com.moduta.rental.regional.application.port.LongUnrecoveredEventPort;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.LongUnrecovered;
import com.moduta.rental.regional.domain.bike.UsageCause;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.CorrectionCause;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.RideEnd;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 도난 전환으로 끝난 대여의 반납(F-RNT-03 A3, S4 4단계). 대여와 자전거를 잠근 뒤에 부른다. */
@Component
@RequiredArgsConstructor
class TheftReturn {

    /** bike의 반영을 기다리는 시간. 지나면 다시 보낸다(D-RNT-118) */
    private static final Duration RESEND_AFTER = Duration.ofMinutes(10);

    private final RentalRepository rentals;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final UsageRestrictionRepository restrictions;
    private final RideEnding endings;
    private final BikeRestrictionEventPort restrictionEvents;
    private final LongUnrecoveredEventPort longUnrecoveredEvents;

    /**
     * 전환 전에 잠갔으면 반납으로 정정하고 도난 때문에 건 점검을 푼다. 전환 뒤에 잠갔으면 자전거만 찾은 것으로 본다.
     *
     * @param before 지정을 풀기 전에 잠그고 읽은 자전거
     * @param stationId 비콘이 설치된 대여소
     */
    void accept(Rental rental, LockedBike before, OffsetDateTime lockedAt, String stationId, OffsetDateTime now) {
        if (!lockedAt.isAfter(Objects.requireNonNull(rental.theftConvertedAt()))) {
            RideEnd end = RideEnd.of(rental, EndReason.RETURNED, lockedAt, stationId);
            endings.correct(rental, end, CorrectionCause.EVIDENCE_RETURN, now);
            endings.resendAsReturned(rental, end, now);
            restrictions
                    .clearUnrecoveredIfActive(rental.bikeNo(), rental.rentalId(), now, now.plus(RESEND_AFTER))
                    .ifPresent(clearSeq -> restrictionEvents.requestUnrecoveredClear(
                            rental.bikeNo(), clearSeq, rental.rentalId(), now));
        }
        // 지정을 푼 뒤의 값으로 빌릴 수 있는지 보도록 다시 읽는다
        LockedBike bike = bikes.lock(rental.bikeNo()).orElseThrow();
        if (isLostByThisRental(rental, bike.usage())) {
            settleBike(rental, bike, stationId, now);
        } else {
            bikes.addToStockIfReleased(before, bike, now);
        }
    }

    /** 뒤에 시작한 대여가 있으면 미회수가 된 것은 그 대여나 그 뒤의 일이다(D-RNT-228). */
    private boolean isLostByThisRental(Rental rental, BikeUsage usage) {
        return usage.status() == UsageStatus.UNRECOVERED
                && "THEFT".equals(usage.unrecoveredReason())
                && !rentals.hasLaterRental(rental);
    }

    private void settleBike(Rental rental, LockedBike bike, String stationId, OffsetDateTime now) {
        BikeUsage before = bike.usage();
        long longChangeSeq =
                usages.move(before, UsageStatus.IDLE, stationId, UsageCause.RETURNED, rental.rentalId(), now);
        if (before.isLongUnrecovered()) {
            longUnrecoveredEvents.publishChanged(new LongUnrecovered(before.bikeNo(), false, longChangeSeq, now), now);
        }
        if (bike.canBeRentedWhenIdle()) {
            bikes.addToStock(stationId, now);
        }
    }
}
