package com.moduta.mileage.api.central.dto;

import java.util.List;
import lombok.Builder;
import lombok.Getter;

/** API-MIL-10 중앙 정책 효과용 마일리지 집계 응답. */
@Getter
@Builder
public class CentralMileageSummaryResponse {

    private final String from;
    private final String to;
    private final SummaryTotal total;
    private final List<TenantSummaryItem> tenants;

    @Getter
    @Builder
    public static class SummaryTotal {
        private final String paidTotal;
        private final String usedTotal;
        private final int rentEarnCount;
        private final int returnEarnCount;
    }

    @Getter
    @Builder
    public static class TenantSummaryItem {
        private final String tenantId;
        private final String paidTotal;
        private final String usedTotal;
        private final int rentEarnCount;
        private final int returnEarnCount;
    }
}
