package com.moduta.prediction.domain.stock;

import java.time.OffsetDateTime;

/** 대여소 하나의 최신 재고와 그 수로 바뀐 시각 */
public record StationStock(int stockCount, OffsetDateTime changedAt) {}
