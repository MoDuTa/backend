package com.moduta.settlement.application.monthly.dto;

import com.moduta.settlement.domain.monthly.SettlementStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SET-01 지자체 정산 내역 조회. 한 달의 정산 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TenantMonthlySettlementResult {
    private final String tenantId;
    private final LocalDate settlementMonth;

    /** 월 정산이 없는 달이면 false이고 금액과 건수는 모두 0이다 */
    private final boolean hasTransactions;

    private final @Nullable SettlementStatus status;
    private final long collectCount;
    private final long collectAmount;
    private final long collectCardAmount;
    private final long collectMileageAmount;
    private final long refundCount;
    private final long refundAmount;
    private final long refundCardAmount;
    private final long refundMileageAmount;
    private final long netCardAmount;
    private final long netMileageAmount;
    private final long settlementAmount;
    private final @Nullable OffsetDateTime closedAt;

    /** 이용권, 미납 납부 순서로 늘 둘이고, 거래가 없는 달이면 비어 있다 */
    private final List<ItemTotalResult> itemTotals;
}
