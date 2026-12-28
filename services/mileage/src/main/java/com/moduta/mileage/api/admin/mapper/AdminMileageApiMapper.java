package com.moduta.mileage.api.admin.mapper;

import com.moduta.mileage.api.admin.dto.AdminMileageSummaryResponse;
import com.moduta.mileage.application.query.GetAdminMileageSummary;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-09 지자체 정책 효과 집계 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface AdminMileageApiMapper {

    AdminMileageSummaryResponse toSummaryResponse(GetAdminMileageSummary.Result result);

    default String toDecimal(long value) {
        return Long.toString(value);
    }
}
