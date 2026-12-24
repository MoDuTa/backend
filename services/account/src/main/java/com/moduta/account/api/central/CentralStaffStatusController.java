package com.moduta.account.api.central;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.application.staff.ChangeAdminStatus.Scope.CENTRAL;

import com.moduta.account.api.AdminStatusRequest;
import com.moduta.account.application.staff.ChangeAdminStatus;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-13 관리자 계정 변경. API-ACC-47 중지, API-ACC-48 재개. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/central/account/admins/{accountId}")
public class CentralStaffStatusController {
    private final ChangeAdminStatus change;

    @PostMapping("/stops")
    public ApiResponse<ChangeAdminStatus.Result> stop(
            CurrentUser user, @PathVariable String accountId, @RequestBody AdminStatusRequest request) {
        return ApiResponse.of(change.execute(actor(user), CENTRAL, accountId, request.version(), true));
    }

    @PostMapping("/resumes")
    public ApiResponse<ChangeAdminStatus.Result> resume(
            CurrentUser user, @PathVariable String accountId, @RequestBody AdminStatusRequest request) {
        return ApiResponse.of(change.execute(actor(user), CENTRAL, accountId, request.version(), false));
    }
}
