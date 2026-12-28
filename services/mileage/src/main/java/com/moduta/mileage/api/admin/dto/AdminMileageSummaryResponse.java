package com.moduta.mileage.api.admin.dto;

import lombok.Builder;
import lombok.Getter;

/** API-MIL-09 지자체 정책 효과용 마일리지 집계 응답. */
@Getter
@Builder
public class AdminMileageSummaryResponse {

    private final String tenantId;
    private final String from;
    private final String to;
    private final String paidTotal;
    private final String usedTotal;
    private final int rentEarnCount;
    private final int returnEarnCount;
}
