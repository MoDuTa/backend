package com.moduta.prediction.domain.forecast;

import java.time.LocalDate;

/**
 * 날짜·구간·예측 모델 버전·산출 범위마다의 오차
 *
 * @param date 예측 기준 시각의 한국 날짜
 * @param storedCount 남긴 오차의 수. 마일리지나 재배치의 영향이 있던 것도 센다
 * @param sum 평균에 쓰는 오차
 */
public record ForecastErrorTotal(
        LocalDate date, int horizonMin, String modelVersion, String calcScope, long storedCount, ErrorSum sum) {}
