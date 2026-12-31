package com.moduta.prediction.domain.forecast;

import java.math.BigDecimal;

/**
 * 대여소 하나의 한 구간 예측값.
 *
 * @param horizonMin 예측 기준 시각부터 구간 끝까지의 분
 * @param expectedStock 구간 끝의 예측 재고. 음수일 수 있다
 */
public record Forecast(
        String stationId,
        int horizonMin,
        BigDecimal expectedRent,
        BigDecimal expectedReturn,
        BigDecimal expectedStock,
        String policy,
        String modelVersion) {}
