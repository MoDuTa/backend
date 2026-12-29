package com.moduta.rental.regional.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.regional.api.internal.dto.GetFieldStatusResponse;
import com.moduta.rental.regional.api.internal.mapper.InternalFieldStatusApiMapper;
import com.moduta.rental.regional.application.field.GetFieldStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-31 현장 현황 조회 */
@RestController
@RequestMapping("/internal/rental/field-status")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.FIELD_OPS)
public class InternalFieldStatusController {

    private final GetFieldStatus getFieldStatus;
    private final InternalFieldStatusApiMapper mapper;

    /** API-RNT-39 현장 현황 조회 */
    @GetMapping
    public ApiResponse<GetFieldStatusResponse> getFieldStatus() {
        return ApiResponse.of(mapper.toResponse(getFieldStatus.execute()));
    }
}
