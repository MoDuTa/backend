package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 대여·반납 내역 목록의 조건.
 *
 * @param startsAt 이때부터 시작한 대여. 없으면 언제 시작했든 찾는다
 * @param endsBefore 이보다 앞서 시작한 대여
 * @param stationId 대여 또는 반납 대여소
 * @param usageStatus 진행 중인 대여의 자전거 이용 상태
 */
public record RentalFilter(
        @Nullable OffsetDateTime startsAt,
        OffsetDateTime endsBefore,
        @Nullable String stationId,
        @Nullable EndReason endReason,
        @Nullable RentalStatus status,
        @Nullable UsageStatus usageStatus) {}
