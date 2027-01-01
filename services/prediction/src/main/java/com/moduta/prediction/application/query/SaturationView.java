package com.moduta.prediction.application.query;

import com.moduta.prediction.domain.relocation.CenterPlan;
import com.moduta.prediction.domain.relocation.PlannedStation;
import com.moduta.prediction.domain.saturation.Saturation;
import com.moduta.prediction.domain.stock.StationStock;
import java.util.Map;
import java.util.Set;

/**
 * 한 시점에 읽은 계획과 재고
 *
 * @param plans 센터마다 마지막으로 받은 계획. 적용 구간이 끝난 것도 있다
 * @param usableCenterIds 포화도 단계에 재고 기준을 쓸 수 있는 센터
 * @param stations 계획에 든 대여소. 적용 구간이 끝난 계획의 것도 있다
 * @param stocks 재고 기록이 있는 대여소의 최신 재고
 */
record SaturationView(
        Map<String, CenterPlan> plans,
        Set<String> usableCenterIds,
        Map<String, PlannedStation> stations,
        Map<String, StationStock> stocks) {

    Saturation of(String stationId) {
        PlannedStation station = stations.get(stationId);
        StationStock stock = stocks.get(stationId);
        return Saturation.of(
                !usableCenterIds.isEmpty(),
                station != null && usableCenterIds.contains(station.centerId()) ? station.standard() : null,
                stock == null ? null : stock.stockCount());
    }
}
