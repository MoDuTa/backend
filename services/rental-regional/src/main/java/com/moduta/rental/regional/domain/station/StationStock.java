package com.moduta.rental.regional.domain.station;

import java.time.OffsetDateTime;

/**
 * 대여소별 재고.
 *
 * @param availableCount 빌려줄 수 있는 대기 자전거 수
 * @param stockSeq 대여소마다 1부터 커지는 차수
 * @param changedAt 이 차수로 바뀐 시각
 */
public record StationStock(String stationId, int availableCount, long stockSeq, OffsetDateTime changedAt) {}
