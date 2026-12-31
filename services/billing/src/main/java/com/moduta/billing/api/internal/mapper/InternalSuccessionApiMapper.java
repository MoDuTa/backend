package com.moduta.billing.api.internal.mapper;

import com.moduta.billing.api.internal.dto.RequestSuccessionRequest;
import com.moduta.billing.api.internal.dto.SuccessionResultResponse;
import com.moduta.billing.application.succession.dto.RequestSuccessionCommand;
import com.moduta.billing.application.succession.dto.SuccessionResult;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-24·25의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalSuccessionApiMapper {

    @Mapping(target = "unsupportedConditions", defaultExpression = "java(java.util.List.of())")
    RequestSuccessionCommand toCommand(RequestSuccessionRequest request);

    SuccessionResultResponse toResponse(SuccessionResult result);

    List<SuccessionResultResponse> toResponses(List<SuccessionResult> results);
}
