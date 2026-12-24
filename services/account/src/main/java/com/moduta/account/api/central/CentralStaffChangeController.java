package com.moduta.account.api.central;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.application.staff.ReissueStaffPassword.Scope.*;

import com.moduta.account.api.StaffChangeRequest;
import com.moduta.account.application.staff.FindStaffRequest;
import com.moduta.account.application.staff.ReissueStaffPassword;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-ACC-13 관리자 계정 변경과 발급·변경 결과 확인. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/central/account")
public class CentralStaffChangeController {
    private final ReissueStaffPassword change;
    private final FindStaffRequest requests;

    // API-ACC-49 관리자 교체·재발급
    @PostMapping("/admins/{accountId}/reissues")
    public ApiResponse<ReissueStaffPassword.Result> reissue(
            CurrentUser user, @PathVariable String accountId, @RequestBody StaffChangeRequest body) {
        return ApiResponse.of(change.execute(actor(user), CENTRAL, accountId, body.command(false)));
    }

    // API-ACC-50 발급·변경 결과 확인
    @GetMapping("/staff-requests/{requestId}")
    public ApiResponse<FindStaffRequest.Result> find(
            CurrentUser user,
            @PathVariable String requestId,
            @RequestParam String action,
            @RequestParam(required = false) @Nullable String targetAccountId) {
        return ApiResponse.of(requests.execute(actor(user), "CENTRAL_MASTER", requestId, action, targetAccountId));
    }
}
