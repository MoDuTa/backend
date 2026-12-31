package com.moduta.settlement.api.central.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SET-03 중앙 월 정산 합계. 금액의 합계는 10진 문자열이다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlySettlementSummaryResponse {
    private final String fromMonth;
    private final String toMonth;
    private final List<ByStatus> byStatus;
    private final Total total;

    /** 한 상태의 합계 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class ByStatus {
        private final String status;
        private final long count;
        private final String netCardAmount;
        private final String netMileageAmount;
        private final String settlementAmount;
    }

    /** 모든 상태의 합계 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Total {
        private final long count;
        private final String netCardAmount;
        private final String netMileageAmount;
        private final String settlementAmount;
    }
}
