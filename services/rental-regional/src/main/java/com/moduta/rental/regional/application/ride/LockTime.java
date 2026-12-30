package com.moduta.rental.regional.application.ride;

import java.time.OffsetDateTime;

/**
 * 잠근 시각(R-RNT-06).
 *
 * @param isEstimated 기준점이 없어 앞선 사건이나 대여 시작 시각으로 정했는지
 */
public record LockTime(OffsetDateTime lockedAt, boolean isEstimated) {}
