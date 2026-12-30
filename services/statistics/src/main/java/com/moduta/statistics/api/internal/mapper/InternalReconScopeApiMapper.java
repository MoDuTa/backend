package com.moduta.statistics.api.internal.mapper;

import com.moduta.statistics.api.internal.dto.ReconScopeResponse;
import com.moduta.statistics.application.recon.dto.ReconScopeResult;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;
import org.mapstruct.ReportingPolicy;

/** API-STT-03 대조 마감 결과 → HTTP 응답 매퍼. */
@Mapper(
        componentModel = "spring",
        unmappedTargetPolicy = ReportingPolicy.ERROR,
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueIterableMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalReconScopeApiMapper {

    ReconScopeResponse toResponse(ReconScopeResult result);

    ReconScopeResponse.SourceReconScopeResponse toSourceResponse(ReconScopeResult.SourceReconScopeResult source);
}
