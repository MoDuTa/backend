package com.moduta.rental.regional.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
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
import com.moduta.rental.regional.api.internal.mapper.InternalFieldWorkApiMapper;
import com.moduta.rental.regional.application.field.ApplyCenterIntake;
import com.moduta.rental.regional.application.field.ApplyFieldFault;
import com.moduta.rental.regional.application.field.ApplyRecoveryFailure;
import com.moduta.rental.regional.application.field.ApplyRepairCompletion;
import com.moduta.rental.regional.application.field.ApplyScan;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-24 현장 작업 반영. 같은 지역의 field-ops와 bike만 부른다. */
@RestController
@RequestMapping("/internal/rental/bikes/{bikeNo}")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.FIELD_OPS)
public class InternalFieldWorkController {

    private static final String BIKE_NO = "[0-9]{3}-[0-9]{6}";

    private final ApplyScan applyScan;
    private final ApplyCenterIntake applyCenterIntake;
    private final ApplyRecoveryFailure applyRecoveryFailure;
    private final ApplyFieldFault applyFieldFault;
    private final ApplyRepairCompletion applyRepairCompletion;
    private final InternalFieldWorkApiMapper mapper;

    /** API-RNT-34 스캔 반영 */
    @PostMapping("/scans")
    public ApiResponse<ApplyScanResponse> applyScan(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo, @Valid @RequestBody ApplyScanRequest request) {
        return ApiResponse.of(mapper.toResponse(applyScan.execute(mapper.toCommand(bikeNo, request))));
    }

    /** API-RNT-35 정비센터 입고 반영 */
    @PostMapping("/center-intakes")
    public ApiResponse<ApplyCenterIntakeResponse> applyCenterIntake(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo,
            @Valid @RequestBody ApplyCenterIntakeRequest request) {
        return ApiResponse.of(mapper.toResponse(applyCenterIntake.execute(mapper.toCommand(bikeNo, request))));
    }

    /** API-RNT-36 회수 실패 신고 반영 */
    @PostMapping("/recovery-failures")
    public ApiResponse<ApplyRecoveryFailureResponse> applyRecoveryFailure(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo,
            @Valid @RequestBody ApplyRecoveryFailureRequest request) {
        return ApiResponse.of(mapper.toResponse(applyRecoveryFailure.execute(mapper.toCommand(bikeNo, request))));
    }

    /** API-RNT-37 작업 중 고장 발견 반영 */
    @PostMapping("/field-faults")
    public ApiResponse<ApplyFieldFaultResponse> applyFieldFault(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo,
            @Valid @RequestBody ApplyFieldFaultRequest request) {
        return ApiResponse.of(mapper.toResponse(applyFieldFault.execute(mapper.toCommand(bikeNo, request))));
    }

    /** API-RNT-38 센터 정비 완료 반영 */
    @PostMapping("/repair-completions")
    @AllowedCallers(ServiceModule.BIKE)
    public ApiResponse<ApplyRepairCompletionResponse> applyRepairCompletion(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo,
            @Valid @RequestBody ApplyRepairCompletionRequest request) {
        return ApiResponse.of(mapper.toResponse(applyRepairCompletion.execute(mapper.toCommand(bikeNo, request))));
    }
}
