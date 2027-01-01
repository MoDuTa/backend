package com.moduta.prediction.domain.forecast;

import java.time.OffsetDateTime;
import java.util.List;

/** 대여소 하나가 한 회차에 받은 구간별 예측값 */
public record StationForecast(OffsetDateTime baseAt, List<Forecast> horizons) {}
