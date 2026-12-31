package com.moduta.settlement.application.monthly.dto;

import com.moduta.settlement.domain.monthly.HoldReason;
import com.moduta.settlement.domain.monthly.SettlementStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-SET-02 중앙 지자체별 월 정산 조회. 지자체·정산월 하나 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlySettlementResult {
    private final String tenantId;
    private final LocalDate settlementMonth;
    private final SettlementStatus status;
    private final @Nullable HoldReason holdReason;
    private final @Nullable OffsetDateTime holdStartedAt;

    /** 보류할 때 저장한 내용 그대로 */
    private final @Nullable JsonNode holdDetail;

    private final long collectCount;
    private final long refundCount;
    private final long netCardAmount;
    private final long netMileageAmount;
    private final long settlementAmount;
    private final @Nullable OffsetDateTime closedAt;
}
