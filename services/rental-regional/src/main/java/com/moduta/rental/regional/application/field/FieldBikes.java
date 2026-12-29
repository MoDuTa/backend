package com.moduta.rental.regional.application.field;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.application.port.StationStockEventPort;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.station.StationStockRepository;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 현장 작업(F-RNT-24)이 함께 쓰는 자전거 잠금과 재고 변경.
 *
 * <p>사본 → 이용 정보 → 사용 제한 → 재고 순으로 잠근다. 사본 갱신(F-RNT-26)과 같은 순서다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class FieldBikes {

    private final BikeCopyRepository copies;
    private final BikeUsageRepository usages;
    private final UsageRestrictionRepository restrictions;
    private final StationStockRepository stocks;
    private final StationStockEventPort stockEvents;
    private final DeploymentNames names;

    /** 자전거를 잠그고 읽는다. 사본에 없는 자전거면 비어 있다. */
    Optional<FieldBike> lock(String bikeNo) {
        return copies.findForUpdate(bikeNo).map(copy -> {
            BikeUsage usage = usages.getForUpdate(bikeNo);
            return new FieldBike(
                    copy, usage, restrictions.hasPending(bikeNo), restrictions.hasPendingInspection(bikeNo));
        });
    }

    /** 자전거 번호나 대여소 번호가 이 지자체의 것인지. 앞 3자리가 지자체 번호다. */
    boolean isLocal(String id) {
        return id.startsWith(names.tenantId().orElseThrow().value() + "-");
    }

    void addToStock(String stationId, OffsetDateTime now) {
        stockEvents.publishChanged(stocks.increase(stationId, now));
    }

    /** 빌릴 수 있던 자전거가 대기에서 나가거나 막히면 그 대여소의 재고를 줄인다. */
    void removeFromStock(FieldBike before, OffsetDateTime now) {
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
