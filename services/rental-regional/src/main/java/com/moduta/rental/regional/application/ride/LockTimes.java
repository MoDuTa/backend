package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.device.DeviceEventRepository;
import com.moduta.rental.regional.domain.device.RideEvent;
import com.moduta.rental.regional.domain.device.TimeRange;
import com.moduta.rental.regional.domain.rental.FeeItems;
import com.moduta.rental.regional.domain.rental.Rental;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 잠근 시각을 이용자에게 유리한 쪽으로 정한다(R-RNT-06). */
@Component
@RequiredArgsConstructor
class LockTimes {

    private final DeviceEventRepository deviceEvents;
    private final AnomalyRepository anomalies;

    /** 대여를 시작하기 전에는 잠글 수 없으므로 시작 시각보다 이르면 시작 시각으로 한다(D-RNT-183). */
    LockTime find(Rental rental, RideEvent event) {
        @Nullable TimeRange occurred = event.occurred();
        OffsetDateTime startedAt = rental.startedAt();
        OffsetDateTime time = occurred != null
                ? occurred.from()
                : deviceEvents.findLastKnownTimeBefore(event.ref()).orElse(startedAt);
        return new LockTime(time.isBefore(startedAt) ? startedAt : time, occurred == null);
    }

    /** 추정한 시각이 실제와 과금 단위보다 크게 다를 수 있으면 이상 건을 남긴다(D-RNT-226). */
    void leaveGap(Rental rental, RideEvent event, LockTime time, OffsetDateTime now) {
        @Nullable FeeItems items = rental.feeItems();
        Duration gap = Duration.between(time.lockedAt(), event.receivedAt());
        if (!time.isEstimated()
                || (items != null && gap.compareTo(Duration.ofMinutes(items.chargeUnitMinutes())) <= 0)) {
            return;
        }
        anomalies.insertIfAbsent(Anomaly.once(
                AnomalyType.TIME_GAP,
                rental.bikeNo(),
                null,
                rental.rentalId(),
                Map.of(
                        "eventSeq", event.ref().eventSeq(),
                        "lockedAt", time.lockedAt(),
                        "receivedAt", event.receivedAt()),
                now));
    }
}
