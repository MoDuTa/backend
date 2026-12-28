package com.moduta.station.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.station.application.stock.CheckReadiness;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-STN-07 운영 준비 점검 */
@RestController
@RequiredArgsConstructor
public class ReadinessController {
    private final CheckReadiness checks;

    @AllowedCallers(ServiceModule.TENANT)
    @GetMapping("/internal/station/readiness-checks")
    public ApiResponse<CheckReadiness.Counts> check(@RequestHeader("X-Tenant-ID") String tenant) {
        return ApiResponse.of(checks.execute(tenant));
    }
}
