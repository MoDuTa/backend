package com.moduta.settlement.api.central.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** API-SET-02 중앙 지자체별 월 정산 목록의 한 줄. 금액의 합계는 10진 문자열이다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlySettlementResponse {
    private final String tenantId;
    private final String settlementMonth;
    private final String status;
    private final @Nullable String holdReason;
    private final @Nullable OffsetDateTime holdStartedAt;
    private final @Nullable JsonNode holdDetail;
    private final long collectCount;
    private final long refundCount;
    private final String netCardAmount;
    private final String netMileageAmount;
    private final String settlementAmount;
    private final @Nullable OffsetDateTime closedAt;
}
