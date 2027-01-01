package com.moduta.prediction.domain.forecast;

/**
 * 구간·예측 모델 버전마다의 예측값 수
 *
 * @param pendingCount 구간이 아직 끝나지 않은 수
 */
public record ForecastTotal(int horizonMin, String modelVersion, long forecastCount, long pendingCount) {}
