package com.moduta.prediction.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.prediction.api.dto.IdFormats;
import com.moduta.prediction.api.internal.dto.GetCenterPlanStateResponse;
import com.moduta.prediction.api.internal.mapper.InternalCenterPlanApiMapper;
import com.moduta.prediction.application.query.GetCenterPlanState;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-PRD-06 계획 최신 상태 제공 */
@RestController
@RequestMapping("/internal/prediction/centers")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.FIELD_OPS)
public class InternalCenterPlanController {

    private final GetCenterPlanState getCenterPlanState;
    private final InternalCenterPlanApiMapper mapper;

    /** API-PRD-07 계획 최신 상태 조회 */
    @GetMapping("/{centerId}/plan-state")
    public ApiResponse<GetCenterPlanStateResponse> getPlanState(
            @PathVariable @Pattern(regexp = IdFormats.ID) String centerId) {
        return ApiResponse.of(mapper.toResponse(getCenterPlanState.execute(centerId)));
    }
}
