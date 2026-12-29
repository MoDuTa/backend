package com.moduta.rental.regional.api.internal.mapper;

import com.moduta.rental.regional.api.internal.dto.ApplyCenterIntakeRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyCenterIntakeResponse;
import com.moduta.rental.regional.api.internal.dto.ApplyFieldFaultRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyFieldFaultResponse;
import com.moduta.rental.regional.api.internal.dto.ApplyRecoveryFailureRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyRecoveryFailureResponse;
import com.moduta.rental.regional.api.internal.dto.ApplyRepairCompletionRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyRepairCompletionResponse;
import com.moduta.rental.regional.api.internal.dto.ApplyScanRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyScanResponse;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeCommand;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeResult;
import com.moduta.rental.regional.application.field.dto.ApplyFieldFaultCommand;
import com.moduta.rental.regional.application.field.dto.ApplyFieldFaultResult;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureCommand;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureResult;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionCommand;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionResult;
import com.moduta.rental.regional.application.field.dto.ApplyScanCommand;
import com.moduta.rental.regional.application.field.dto.ApplyScanResult;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-34~38의 요청과 응답. 거절 사유가 없으면 반영한 것이다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalFieldWorkApiMapper {

    ApplyScanCommand toCommand(String bikeNo, ApplyScanRequest request);

    ApplyCenterIntakeCommand toCommand(String bikeNo, ApplyCenterIntakeRequest request);

    ApplyRecoveryFailureCommand toCommand(String bikeNo, ApplyRecoveryFailureRequest request);

    ApplyFieldFaultCommand toCommand(String bikeNo, ApplyFieldFaultRequest request);

    ApplyRepairCompletionCommand toCommand(String bikeNo, ApplyRepairCompletionRequest request);

    @Mapping(target = "result", expression = "java(result.rejectCode() == null ? \"APPLIED\" : \"REJECTED\")")
    @Mapping(target = "finalResult", constant = "true")
    ApplyScanResponse toResponse(ApplyScanResult result);

    @Mapping(target = "result", expression = "java(result.rejectCode() == null ? \"APPLIED\" : \"REJECTED\")")
    @Mapping(target = "finalResult", constant = "true")
    ApplyCenterIntakeResponse toResponse(ApplyCenterIntakeResult result);

    @Mapping(target = "result", expression = "java(result.rejectCode() == null ? \"APPLIED\" : \"REJECTED\")")
    @Mapping(target = "finalResult", constant = "true")
    ApplyRecoveryFailureResponse toResponse(ApplyRecoveryFailureResult result);

    @Mapping(
            target = "result",
            expression = "java(result.rejectCode() == null ? \"INSPECTION_REQUESTED\" : \"REJECTED\")")
    @Mapping(target = "finalResult", constant = "true")
    // 빌더의 setSeq를 MapStruct가 seq의 setter로 읽는다
    @Mapping(target = "seq", source = "setSeq")
    ApplyFieldFaultResponse toResponse(ApplyFieldFaultResult result);

    @Mapping(target = "result", expression = "java(result.rejectCode() == null ? \"APPLIED\" : \"REJECTED\")")
    @Mapping(target = "finalResult", expression = "java(!result.isRetryable())")
    ApplyRepairCompletionResponse toResponse(ApplyRepairCompletionResult result);
}
