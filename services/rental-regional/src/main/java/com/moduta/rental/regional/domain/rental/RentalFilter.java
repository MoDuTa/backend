package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import org.jspecify.annotations.Nullable;

/**
 * 대여·반납 내역 목록의 조건.
 *
 * @param period 대여 시작 날짜
 * @param stationId 대여 또는 반납 대여소
 * @param usageStatus 진행 중인 대여의 자전거 이용 상태
 */
public record RentalFilter(
        DatePeriod period,
        @Nullable String stationId,
        @Nullable EndReason endReason,
        @Nullable RentalStatus status,
        @Nullable UsageStatus usageStatus) {}
