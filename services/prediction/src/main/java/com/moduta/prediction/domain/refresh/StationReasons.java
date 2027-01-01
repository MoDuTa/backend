package com.moduta.prediction.domain.refresh;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 한 호출에서 대여소의 결과가 없는 사유.
 *
 * @param centers 센터 단위로 버린 사유. 그 센터의 대여소에 모두 쓴다
 * @param stations 대여소를 입력이나 응답에서 뺀 사유
 * @param holds AI가 보류한 사유
 */
public record StationReasons(Map<String, String> centers, Map<String, String> stations, Map<String, String> holds) {

    /** 더 넓게 버린 것부터 고른다(API-PRD-02). 결과를 저장했거나 사유가 없으면 null이다. */
    public @Nullable String find(String stationId, @Nullable String centerId) {
        String center = centerId == null ? null : centers.get(centerId);
        if (center != null) {
            return center;
        }
        String station = stations.get(stationId);
        return station != null ? station : holds.get(stationId);
    }
}
