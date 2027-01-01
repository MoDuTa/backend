package com.moduta.rental.regional.application.bike;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.application.port.StationStockEventPort;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import com.moduta.rental.regional.domain.copy.BikeCopy;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.station.StationStockRepository;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 대여와 현장 작업(F-RNT-24)이 함께 쓰는 자전거 잠금과 재고 변경.
 *
 * <p>사본 → 이용 정보 → 사용 제한 → 재고 순으로 잠근다. 사본 갱신(F-RNT-26)과 같은 순서다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BikeLocks {

    private final BikeCopyRepository copies;
    private final BikeUsageRepository usages;
    private final UsageRestrictionRepository restrictions;
    private final StationStockRepository stocks;
    private final StationStockEventPort stockEvents;
    private final DeploymentNames names;

    /** 자전거를 잠그고 읽는다. 사본에 없는 자전거면 비어 있다. */
    public Optional<LockedBike> lock(String bikeNo) {
        return copies.findForUpdate(bikeNo).map(copy -> toBike(copy, usages.getForUpdate(bikeNo)));
    }

    /** 자전거를 잠그지 않고 읽는다. 읽은 뒤에 바뀔 수 있으므로 안내에만 쓴다. 사본에 없는 자전거면 비어 있다. */
    public Optional<LockedBike> read(String bikeNo) {
        return copies.find(bikeNo).map(copy -> toBike(copy, usages.get(bikeNo)));
    }

    private LockedBike toBike(BikeCopy copy, BikeUsage usage) {
        String bikeNo = usage.bikeNo();
        return new LockedBike(copy, usage, restrictions.hasPending(bikeNo), restrictions.hasPendingInspection(bikeNo));
    }

    /** 자전거, 대여소, 대여 요청의 번호가 이 지자체의 것인지. 앞 3자리가 지자체 번호다. */
    public boolean isLocal(String id) {
        return id.startsWith(names.tenantId().orElseThrow().value() + "-");
    }

    public void addToStock(String stationId, OffsetDateTime now) {
        stockEvents.publishChanged(stocks.increase(stationId, now));
    }

    /** 사용 제한을 풀어 대기 자전거를 빌릴 수 있게 됐으면 지금 대여소의 재고를 늘린다(R-RNT-14). */
    public void addToStockIfReleased(LockedBike before, LockedBike after, OffsetDateTime now) {
        String stationId = after.usage().currentStationId();
        if (!before.isRentable() && after.isRentable() && stationId != null) {
            addToStock(stationId, now);
        }
    }

    /** 대기 자전거를 다른 대여소로 옮기면 재고도 옮긴다. 서로 자리를 바꾸는 두 요청이 기다리지 않게 대여소 번호 순으로 바꾼다. */
    public void moveStock(LockedBike before, String toStationId, OffsetDateTime now) {
        if (!before.isRentable()) {
            return;
        }
        if (toStationId.compareTo(Objects.requireNonNull(before.usage().currentStationId())) < 0) {
            addToStock(toStationId, now);
            removeFromStock(before, now);
        } else {
            removeFromStock(before, now);
            addToStock(toStationId, now);
        }
    }

    /** 빌릴 수 있던 자전거가 대기에서 나가거나 막히면 그 대여소의 재고를 줄인다. */
    public void removeFromStock(LockedBike before, OffsetDateTime now) {
        String stationId = before.usage().currentStationId();
        if (!before.isRentable() || stationId == null) {
            return;
        }
        stocks.decreaseIfAvailable(stationId, now)
                .ifPresentOrElse(
                        stockEvents::publishChanged,
                        () -> log.warn("대여소 재고가 이미 0이라 줄이지 못했습니다. 다시 세기에서 맞춥니다: {}", stationId));
    }
}
