package com.moduta.prediction.domain.refresh;

/** AI팀 예측 API의 종류. 운영 경보에도 이 순서로 담는다(API 명세서 4.4). */
public enum ApiType {
    FORECAST,
    MILEAGE,
    TRUCK
}
