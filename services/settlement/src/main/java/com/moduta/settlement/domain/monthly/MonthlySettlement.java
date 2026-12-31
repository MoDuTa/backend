package com.moduta.settlement.domain.monthly;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 지자체·정산월 하나의 월 정산(ERD 3.1)
 *
 * @param revision 반영 순번. 비교한 뒤에 바뀌었으면 확정하지 않는다
 * @param totals 지금까지 반영한 합계. 확정한 달은 더 바뀌지 않아 확정할 때 저장한 금액과 같다
 * @param pendingRefundCount 대기 환불 건수. 합계에는 없다
 * @param holdStartedAt 처음 보류한 시각. 확정한 뒤에도 남는다
 * @param holdDetail 저장한 보류 내용({@link HoldDetail}) 그대로
 */
public record MonthlySettlement(
        String tenantId,
        LocalDate settlementMonth,
        SettlementStatus status,
        long revision,
        MonthlyTotals totals,
        int pendingRefundCount,
        @Nullable HoldReason holdReason,
        @Nullable OffsetDateTime holdStartedAt,
        @Nullable JsonNode holdDetail,
        @Nullable OffsetDateTime closedAt) {}
