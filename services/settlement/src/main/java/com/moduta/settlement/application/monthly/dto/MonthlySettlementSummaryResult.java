package com.moduta.settlement.application.monthly.dto;

import com.moduta.settlement.domain.monthly.SettlementStatus;
import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SET-02 중앙 지자체별 월 정산 조회. 조건 전체의 상태별 합계와 총합 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlySettlementSummaryResult {
    private final LocalDate fromMonth;
    private final LocalDate toMonth;

    /** 집계 중, 보류, 확정 순서로 늘 셋이다 */
    private final List<ByStatus> byStatus;

    private final Total total;

    /** 한 상태의 합계 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class ByStatus {
        private final SettlementStatus status;
        private final long count;
        private final long netCardAmount;
        private final long netMileageAmount;
        private final long settlementAmount;
    }

    /** 모든 상태의 합계 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Total {
        private final long count;
        private final long netCardAmount;
        private final long netMileageAmount;
        private final long settlementAmount;
    }
}
