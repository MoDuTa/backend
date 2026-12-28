package com.moduta.mileage.api.central.mapper;

import com.moduta.mileage.api.central.dto.CentralMileageSummaryResponse;
import com.moduta.mileage.application.query.GetCentralMileageSummary;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-10 중앙 정책 효과 집계 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface CentralSummaryApiMapper {

    CentralMileageSummaryResponse toSummaryResponse(GetCentralMileageSummary.Result result);

    default String toDecimal(long value) {
        return Long.toString(value);
    }
}
