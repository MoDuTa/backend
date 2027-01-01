package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 예측 API 하나의 지자체 예측 상태.
 *
 * @param refreshStatus 첫 성공 전이면 null
 * @param lastSuccessBaseAt 마지막으로 성공한 회차. 첫 성공 전이면 null
 */
public record ApiState(
        ApiType apiType,
        @Nullable RefreshStatus refreshStatus,
        @Nullable OffsetDateTime lastSuccessBaseAt,
        @Nullable OffsetDateTime statusChangedAt) {}
