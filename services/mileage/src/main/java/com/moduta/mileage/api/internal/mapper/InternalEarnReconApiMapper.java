package com.moduta.mileage.api.internal.mapper;

import com.moduta.mileage.api.internal.dto.EarnReconScopeResponse;
import com.moduta.mileage.application.earn.GetEarnReconScope;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-15 적립 대조 마감 결과 응답 매퍼. */
@Mapper(componentModel = "spring", nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalEarnReconApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    @Mapping(target = "isCompleted", source = "isCompleted")
    @Mapping(target = "closedAt", expression = "java(toKst(result.closedAt()))")
    EarnReconScopeResponse toResponse(GetEarnReconScope.Result result);

    default @Nullable OffsetDateTime toKst(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(KST);
    }
}
