package com.moduta.account.api.admin;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.application.staff.ReissueStaffPassword.Scope.*;

import com.moduta.account.api.StaffChangeRequest;
import com.moduta.account.api.mapper.StaffChangeApiMapper;
import com.moduta.account.application.staff.FindStaffRequest;
import com.moduta.account.application.staff.ReissueStaffPassword;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-ACC-13 관리자 계정 변경, F-ACC-16 배송기사 임시 비밀번호 재발급과 발급·변경 결과 확인. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/account")
public class AdminStaffChangeController {
    private final ReissueStaffPassword change;
    private final FindStaffRequest requests;
    private final StaffChangeApiMapper mapper;

    // API-ACC-32 관리자 교체·재발급
    @PostMapping("/admins/{accountId}/reissues")
    public ApiResponse<ReissueStaffPassword.Result> reissue(
            CurrentUser user, @PathVariable String accountId, @RequestBody StaffChangeRequest body) {
        return ApiResponse.of(change.execute(actor(user), LOCAL, accountId, body.command(false)));
    }

    // API-ACC-39 배송기사 임시 비밀번호 재발급
    @PostMapping("/drivers/{driverId}/reissues")
    public ApiResponse<StaffChangeApiMapper.Driver> driver(
            CurrentUser user, @PathVariable String driverId, @RequestBody StaffChangeRequest body) {
        return ApiResponse.of(mapper.driver(change.execute(actor(user), DRIVER, driverId, body.command(true))));
    }

    // API-ACC-41 발급·변경 결과 확인
    @GetMapping("/staff-requests/{requestId}")
    public ApiResponse<FindStaffRequest.Result> find(
            CurrentUser user,
            @PathVariable String requestId,
            @RequestParam String action,
            @RequestParam(required = false) @Nullable String targetAccountId) {
        return ApiResponse.of(requests.execute(actor(user), "TENANT_MASTER", requestId, action, targetAccountId));
    }
}
