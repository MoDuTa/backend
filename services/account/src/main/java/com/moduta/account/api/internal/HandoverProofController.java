package com.moduta.account.api.internal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.signup.ReadHandoverProofs;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-29 이관 회원 일괄 등록 P3. Tenant의 철거 전 대조 전용이다. */
@RestController
@RequiredArgsConstructor
public class HandoverProofController {
    private final ReadHandoverProofs proofs;

    /** API-ACC-77 철거 전 계정 인수 증빙 조회 */
    @AllowedCallers(ServiceModule.TENANT)
    @GetMapping("/internal/account/migrations/handover-proofs")
    public ApiResponse<ReadHandoverProofs.Result> listHandoverProofs(
            @RequestHeader("X-Request-ID") String requestId,
            @RequestHeader(name = "X-Tenant-ID", defaultValue = "") String tenant,
            @RequestParam(defaultValue = "") String endAppliedNo) {
        if (!requestId.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
            throw ACC_INVALID_REQUEST.failure();
        if (!tenant.matches("[0-9]{3}") || !endAppliedNo.matches("[0-9]{1,16}"))
            throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        return ApiResponse.of(proofs.execute(tenant, Long.parseLong(endAppliedNo)));
    }
}
