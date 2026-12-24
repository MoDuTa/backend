package com.moduta.rental.regional.application.copy;

import com.moduta.rental.regional.application.port.StationStockEventPort;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import com.moduta.rental.regional.domain.copy.BikeCopy;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import com.moduta.rental.regional.domain.station.StationStockRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-26 사본 갱신·대조(1·2단계, 자전거). 자전거 사본과 요청한 사용 제한을 바꾸고, 대여 가능 수가 달라지면 재고 변경을 알린다.
 *
 * <p>사본 → 이용 정보 → 사용 제한 → 재고 순으로 잠근다. 이용 상태를 바꾸는 기능도 이용 정보를 먼저 잠그므로 재고를 두 번 세지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyBikeChange {

    private final BikeCopyRepository bikes;
    private final BikeUsageRepository usages;
    private final UsageRestrictionRepository restrictions;
    private final StationStockRepository stocks;
    private final StationStockEventPort stockEvents;
    private final Clock clock;

    /**
     * 사본보다 큰 버전일 때만 반영한다(D-RNT-103).
     *
     * @return 반영했는지
     */
    @Transactional
    public boolean execute(BikeSnapshot bike) {
        OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        String bikeNo = bike.bikeNo();
        boolean wasOperable = false;
        if (bikes.insertIfAbsent(bike) == 0) {
            BikeCopy before = bikes.getForUpdate(bikeNo);
            if (bikes.updateIfNewer(bike) == 0) {
                return false;
            }
            wasOperable = before.isOperable();
        }
        usages.createIfAbsent(bikeNo, now);
        Optional<String> idleStation = usages.lockAndFindIdleStation(bikeNo);

        boolean wasRentable = wasOperable && !restrictions.hasPending(bikeNo);
        bike.reasons().forEach(reason -> restrictions.applyReason(bikeNo, reason, now));
        boolean isRentable = bike.isOperable() && !restrictions.hasPending(bikeNo);
        if (wasRentable != isRentable) {
            idleStation.ifPresent(stationId -> changeStock(stationId, isRentable, now));
        }
        return true;
    }

    private void changeStock(String stationId, boolean isRentable, OffsetDateTime now) {
        if (isRentable) {
            stockEvents.publishChanged(stocks.increase(stationId, now));
            return;
        }
        stocks.decreaseIfAvailable(stationId, now)
                .ifPresentOrElse(
                        stockEvents::publishChanged,
                        () -> log.warn("대여소 재고가 이미 0이라 줄이지 못했습니다. 다시 세기에서 맞춥니다: {}", stationId));
    }
}
