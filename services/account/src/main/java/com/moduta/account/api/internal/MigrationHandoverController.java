package com.moduta.account.api.internal;

import com.moduta.account.application.signup.TakeOverMigration;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-29 이관 회원 일괄 등록 P2. 운영 종료 후 지역 Integration의 미확정 건을 인수한다. */
@RestController
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.INTEGRATION)
public class MigrationHandoverController {
    private final TakeOverMigration handover;

    @PostMapping("/internal/account/migrations/handovers")
    public ApiResponse<TakeOverMigration.Result> handovers(
            @RequestHeader("X-Tenant-ID") String tenant, @RequestBody TakeOverMigration.Command command) {
        return ApiResponse.of(handover.execute(tenant, command));
    }
}
