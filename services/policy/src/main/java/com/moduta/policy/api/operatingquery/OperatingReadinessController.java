package com.moduta.policy.api.operatingquery;

import static com.moduta.common.core.service.ServiceModule.TENANT;
import static com.moduta.policy.domain.PolicyError.POL_INVALID_INPUT;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.policy.application.operatingquery.ReadOperatingReadiness;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-POL-10 지자체 활성화·재개 준비 확인 */
@RestController
@RequiredArgsConstructor
public class OperatingReadinessController {
    private final ReadOperatingReadiness readiness;

    // API-POL-17 활성화·재개 준비 확인
    @AllowedCallers(TENANT)
    @GetMapping("/internal/policy/readiness-checks")
    public ApiResponse<?> readiness(@RequestParam String tenantId) {
        if (!tenantId.matches("(?!000)[0-9]{3}")) throw POL_INVALID_INPUT.failure();
        return ApiResponse.of(readiness.execute(tenantId));
    }
}
