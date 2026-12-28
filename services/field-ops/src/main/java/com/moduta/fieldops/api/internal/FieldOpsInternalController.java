package com.moduta.fieldops.api.internal;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.fieldops.api.internal.dto.OperationStatusResponse.Snapshot;
import com.moduta.fieldops.api.internal.mapper.InternalApiMapper;
import com.moduta.fieldops.application.operation.GetOperationStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-FOP-13 prediction용 센터별 운행 현황 내부 API. */
@Tag(name = "Internal Field-Ops", description = "현장 작업 내부 연동 API (F-FOP-13)")
@RestController
@RequestMapping("/internal/field-ops")
@RequiredArgsConstructor
public class FieldOpsInternalController {
    private static final String UUID_V7_REGEX = "[a-f0-9]{8}-[a-f0-9]{4}-7[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}";

    private final GetOperationStatus operationStatus;
    private final InternalApiMapper mapper;

    @Operation(summary = "API-FOP-40 운행 현황", description = "prediction이 AI 입력으로 사용하는 센터별 운행 현황을 반환한다.")
    @AllowedCallers(ServiceModule.PREDICTION)
    @GetMapping("/operation-status")
    public ApiResponse<Snapshot> operationStatus(@RequestParam(required = false) @Nullable String centerId) {
        if (centerId != null && !centerId.matches(UUID_V7_REGEX)) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        return ApiResponse.of(mapper.toResponse(operationStatus.execute(centerId)));
    }
}
