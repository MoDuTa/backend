package com.moduta.prediction.domain.refresh;

import org.jspecify.annotations.Nullable;

/**
 * 호출 하나가 예측 상태에 남긴 변화.
 *
 * @param stateAfter 첫 성공 전이면 null
 * @param alert 보낼 경보가 없으면 null
 */
public record StateChange(
        @Nullable RefreshStatus stateAfter,
        boolean isStateChanged,
        @Nullable CallAlert alert) {}
