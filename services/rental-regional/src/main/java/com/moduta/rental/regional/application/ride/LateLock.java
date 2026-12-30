package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.device.RideEvent;
import com.moduta.rental.regional.domain.rental.Rental;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;

/** 대여가 끝난 뒤에 온 잠금 한 건 */
public record LateLock(RideEvent event, LockTime time) {

    /** 종료된 대여의 잠금(F-RNT-03 E4) */
    static Anomaly anomaly(Rental rental, RideEvent event, LockTime time, OffsetDateTime now) {
        return Anomaly.once(
                AnomalyType.LOCK_AFTER_END,
                rental.bikeNo(),
                null,
                rental.rentalId(),
                Map.of(
                        "eventSeq", event.ref().eventSeq(),
                        "lockedAt", time.lockedAt(),
                        "endReason", Objects.requireNonNull(rental.endReason()).name(),
                        "endedAt", Objects.requireNonNull(rental.endedAt())),
                now);
    }
}
