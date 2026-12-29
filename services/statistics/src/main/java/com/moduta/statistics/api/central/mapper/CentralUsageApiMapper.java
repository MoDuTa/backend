package com.moduta.statistics.api.central.mapper;

import com.moduta.statistics.api.central.dto.UsageStatisticsResponse;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;
import org.mapstruct.ReportingPolicy;

/** API-STT-01 이용 현황 조회 결과 → HTTP 응답 매퍼. */
@Mapper(
        componentModel = "spring",
        unmappedTargetPolicy = ReportingPolicy.ERROR,
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueIterableMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface CentralUsageApiMapper {

    UsageStatisticsResponse toResponse(UsageStatisticsResult result);

    UsageStatisticsResponse.PeriodResponse toPeriodResponse(UsageStatisticsResult.PeriodResult period);

    UsageStatisticsResponse.SummaryResponse toSummaryResponse(UsageStatisticsResult.SummaryResult summary);

    UsageStatisticsResponse.TrendPointResponse toTrendPointResponse(UsageStatisticsResult.TrendPointResult point);

    UsageStatisticsResponse.TenantUsageResponse toTenantUsageResponse(UsageStatisticsResult.TenantUsageResult tenant);
}
