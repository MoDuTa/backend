package com.moduta.statistics.application.usage.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STT-01 전국·지자체별 이용 현황 조회 명령. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetUsageStatisticsCommand {

    private final @Nullable String period;
    private final @Nullable String startDate;
    private final @Nullable String endDate;
    private final @Nullable String unit;
    private final @Nullable String tenantId;
}
