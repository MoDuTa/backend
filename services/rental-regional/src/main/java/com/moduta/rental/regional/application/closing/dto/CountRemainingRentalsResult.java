package com.moduta.rental.regional.application.closing.dto;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 정리 전 남은 대여 수
 *
 * @param appliedNo 사본의 현재 적용 번호. 사본이 없으면 없다
 * @param isEndReflected 받은 번호의 종료 적용 확정을 사본에 반영했는지
 * @param remainingCount 남은 대여 수. 반영 전이면 세지 않아 없다
 */
public record CountRemainingRentalsResult(
        String tenantId,
        @Nullable Long appliedNo,
        boolean isEndReflected,
        @Nullable Integer remainingCount,
        OffsetDateTime countedAt) {}
