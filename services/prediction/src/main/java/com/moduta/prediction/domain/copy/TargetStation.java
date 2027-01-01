package com.moduta.prediction.domain.copy;

import org.jspecify.annotations.Nullable;

/**
 * 예측 대상인 운영 대여소.
 *
 * @param centerId 담당 센터. 모르면 null
 */
public record TargetStation(String stationId, @Nullable String centerId, int rackCount) {}
