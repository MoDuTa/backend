package com.moduta.account.api.internal;

import com.moduta.account.application.signup.ListMemberRequests;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-29 이관 회원 일괄 등록 P4 회원의 계정 요청 번호 조회. */
@RestController
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.INTEGRATION)
public class InternalMemberRequestsController {
    private static final String UUID_V7 = "(?i)[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

    private final ListMemberRequests requests;

    @GetMapping("/internal/account/migrations/member-requests")
    public ApiResponse<ListMemberRequests.Result> list(
            @RequestHeader("X-Tenant-ID") String tenantId,
            @RequestHeader("X-Request-ID") @Pattern(regexp = UUID_V7) String requestId,
            @RequestParam @Pattern(regexp = UUID_V7) String userId) {
        return ApiResponse.of(requests.execute(tenantId, userId));
    }
}
