package com.moduta.prediction.application.query.dto;

import com.moduta.prediction.domain.refresh.ApiState;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 관리자 재고·예측 현황의 한 쪽
 *
 * @param baseAt 재고 기준이나 트럭 목표를 마지막으로 저장한 회차. 저장한 적이 없으면 null
 * @param refreshStates 예측 API 셋의 상태. 늘 셋이다
 * @param nextCursor 다음 쪽이 없으면 null
 */
public record ListStationPredictionsResult(
        @Nullable OffsetDateTime baseAt,
        List<ApiState> refreshStates,
        List<StationPredictionResult> stations,
        @Nullable String nextCursor,
        int size) {}
