package com.moduta.rental.regional.domain.anomaly;

import org.jspecify.annotations.Nullable;

/**
 * 처리할 이상 건의 지금 상태.
 *
 * @param relatedId 관련 번호. 요금 항목 없음이면 대여 번호다
 */
public record AnomalyState(AnomalyType type, @Nullable String relatedId, boolean isClosed) {}
