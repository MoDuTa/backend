package com.moduta.settlement.api.admin.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SET-01 지자체 월 정산의 한 달. 금액의 합계는 10진 문자열이다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TenantMonthlySettlementResponse {
    private final String tenantId;
    private final String settlementMonth;
    private final boolean hasTransactions;
    private final @Nullable String status;
    private final long collectCount;
    private final String collectAmount;
    private final String collectCardAmount;
    private final String collectMileageAmount;
    private final long refundCount;
    private final String refundAmount;
    private final String refundCardAmount;
    private final String refundMileageAmount;
    private final String netCardAmount;
    private final String netMileageAmount;
    private final String settlementAmount;
    private final @Nullable OffsetDateTime closedAt;
    private final List<ItemTotalResponse> itemTotals;
}
