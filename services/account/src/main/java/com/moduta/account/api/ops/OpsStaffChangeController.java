package com.moduta.account.api.ops;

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
@RequestMapping("/ops/account")
public class OpsStaffChangeController {
    private final ReissueStaffPassword change;
    private final FindStaffRequest requests;

    // API-ACC-52 관리자 교체·재발급
    @PostMapping("/central-masters/reissues")
    public ApiResponse<ReissueStaffPassword.Result> reissue(CurrentUser user, @RequestBody StaffChangeRequest body) {
        return ApiResponse.of(change.execute(actor(user), MASTER, null, body.command(false)));
    }

    // API-ACC-70 account 운영 담당자 임시 비밀번호 재발급
    @PostMapping("/operators/{accountId}/reissues")
    public ApiResponse<ReissueStaffPassword.Result> operator(
            CurrentUser user, @PathVariable String accountId, @RequestBody StaffChangeRequest body) {
        return ApiResponse.of(change.execute(actor(user), OPERATOR, accountId, body.command(true)));
    }

    // API-ACC-53 발급·변경 결과 확인
    @GetMapping("/staff-requests/{requestId}")
    public ApiResponse<FindStaffRequest.Result> find(
            CurrentUser user,
            @PathVariable String requestId,
            @RequestParam String action,
            @RequestParam(required = false) @Nullable String targetAccountId) {
        return ApiResponse.of(requests.execute(actor(user), "ROOT", requestId, action, targetAccountId));
    }
}
