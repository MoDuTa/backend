package com.moduta.account.api.internal;

import com.moduta.account.application.staff.IssueTenantMaster;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-18 지자체 MASTER 발급 */
@RestController
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.TENANT)
public class TenantMasterController {
    private final IssueTenantMaster issue;

    @PostMapping("/internal/account/tenant-masters")
    public ApiResponse<IssueTenantMaster.Result> issue(@RequestBody IssueTenantMaster.Command request) {
        return ApiResponse.of(issue.execute(request));
    }
}
