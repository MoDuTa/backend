package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.port.BikeRestrictionEventPort;
import com.moduta.rental.regional.application.port.StationStockEventPort;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.station.StationStockRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * LTE 메시지가 다시 온 자전거의 LTE 이상 지정을 푼다(F-RNT-16 6단계). 오래전에 보낸 메시지가 늦게 온 것이면 풀지 않는다(D-RNT-188).
 *
 * <p>사본 → 이용 정보 → 사용 제한 → 재고 순으로 잠근다. 사본 갱신(F-RNT-26)과 같은 순서다.
 */
@Component
@RequiredArgsConstructor
class LteFaultRelease {

    /** bike의 반영을 기다리는 시간(기능명세서 0.5, D-RNT-118) */
    private static final Duration RESEND_AFTER = Duration.ofMinutes(10);

    /** 마지막 LTE 수신 뒤 이만큼 지나면 LTE 이상이다(기능명세서 0.5, D-RNT-88) */
    private static final Duration FAULT_AFTER = Duration.ofMinutes(25);

    private final BikeCopyRepository bikes;
    private final BikeUsageRepository usages;
    private final UsageRestrictionRepository restrictions;
    private final StationStockRepository stocks;
    private final BikeRestrictionEventPort restrictionEvents;
    private final StationStockEventPort stockEvents;

    /** @param lteReceivedAt 이 메시지를 반영한 뒤의 마지막 LTE 수신 시각 */
    void releaseIfFaulty(String bikeNo, OffsetDateTime lteReceivedAt, OffsetDateTime now) {
        // 거의 모든 메시지는 여기서 끝난다. 대여가 쓰는 행을 잠그지 않는다
        if (!lteReceivedAt.plus(FAULT_AFTER).isAfter(now) || !restrictions.hasActiveLteFault(bikeNo)) {
            return;
        }
        boolean isOperable = bikes.getForUpdate(bikeNo).isOperable();
        Optional<String> idleStation = usages.lockAndFindIdleStation(bikeNo);
        boolean wasPending = restrictions.hasPending(bikeNo);
        Optional<Long> clearSeq = restrictions.clearLteFaultIfActive(bikeNo, now, now.plus(RESEND_AFTER));
        if (clearSeq.isEmpty()) {
            return;
        }
        usages.clearLteFault(bikeNo);
        restrictionEvents.requestLteFaultClear(bikeNo, clearSeq.get(), now);
        if (isOperable && wasPending && !restrictions.hasPending(bikeNo)) {
            idleStation.ifPresent(stationId -> stockEvents.publishChanged(stocks.increase(stationId, now)));
        }
    }
}
