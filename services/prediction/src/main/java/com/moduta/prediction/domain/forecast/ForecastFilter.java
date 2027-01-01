package com.moduta.prediction.domain.forecast;

import com.moduta.prediction.domain.QueryPeriod;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * 집계할 예측값을 고르는 조건(F-PRD-02)
 *
 * @param modelVersion 예측 모델 버전. 없으면 모든 버전
 * @param stationId 없으면 지자체 전체
 */
public record ForecastFilter(
        QueryPeriod period,
        @Nullable String modelVersion,
        @Nullable String stationId) {

    /** 보존 기간 안의 예측값만 고른다. 모두 지난 기간이면 비어 있다. */
    public Optional<ForecastFilter> retainedAt(OffsetDateTime now) {
        return period.retainedAt(now).map(retained -> new ForecastFilter(retained, modelVersion, stationId));
    }

    /** 없는 조건은 문장에서 뺀다. 넣어 두면 대여소 하나를 볼 때 색인을 타지 못할 수 있다. */
    String where() {
        return " WHERE base_at >= :from AND base_at < :to"
                + (modelVersion == null ? "" : " AND forecast_model_version = :modelVersion")
                + (stationId == null ? "" : " AND station_id = :stationId");
    }

    Map<String, Object> params() {
        Map<String, Object> params = new HashMap<>();
        params.put("from", period.from());
        params.put("to", period.to());
        if (modelVersion != null) {
            params.put("modelVersion", modelVersion);
        }
        if (stationId != null) {
            params.put("stationId", stationId);
        }
        return params;
    }
}
