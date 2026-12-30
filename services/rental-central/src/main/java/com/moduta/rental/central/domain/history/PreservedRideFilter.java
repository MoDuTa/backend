package com.moduta.rental.central.domain.history;

import org.jspecify.annotations.Nullable;

/**
 * 보존본 목록의 조건.
 *
 * @param period 대여 시작 날짜
 * @param stationId 대여 또는 반납 대여소
 */
public record PreservedRideFilter(
        DatePeriod period,
        @Nullable String stationId,
        @Nullable EndReason endReason) {}
