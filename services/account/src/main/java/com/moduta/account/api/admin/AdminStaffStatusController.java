package com.moduta.account.api.admin;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.application.staff.ChangeAdminStatus.Scope.LOCAL;

import com.moduta.account.api.AdminStatusRequest;
import com.moduta.account.application.staff.ChangeAdminStatus;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-13 관리자 계정 변경. API-ACC-30 중지, API-ACC-31 재개. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/account/admins/{accountId}")
public class AdminStaffStatusController {
    private final ChangeAdminStatus change;

    @PostMapping("/stops")
    public ApiResponse<ChangeAdminStatus.Result> stop(
            CurrentUser user, @PathVariable String accountId, @RequestBody AdminStatusRequest request) {
        return ApiResponse.of(change.execute(actor(user), LOCAL, accountId, request.version(), true));
    }

    @PostMapping("/resumes")
    public ApiResponse<ChangeAdminStatus.Result> resume(
            CurrentUser user, @PathVariable String accountId, @RequestBody AdminStatusRequest request) {
        return ApiResponse.of(change.execute(actor(user), LOCAL, accountId, request.version(), false));
    }
}
