package com.moduta.settlement.application.monthly.dto;

import com.moduta.settlement.domain.monthly.SettlementStatus;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SET-02 중앙 지자체별 월 정산 조회. 목록을 고르는 조건이고 정산월은 받은 문자열 그대로다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListMonthlySettlementsCommand {
    private final String fromMonth;
    private final String toMonth;
    private final @Nullable String tenantId;
    private final @Nullable SettlementStatus status;
    private final @Nullable String cursor;
    private final int size;
}
