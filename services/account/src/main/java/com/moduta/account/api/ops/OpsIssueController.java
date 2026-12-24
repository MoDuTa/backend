package com.moduta.account.api.ops;

import com.moduta.account.api.StaffHeaders;
import com.moduta.account.api.dto.StaffIssue.*;
import com.moduta.account.api.mapper.StaffIssueApiMapper;
import com.moduta.account.application.staff.IssueAdmin;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-11 관리자 계정 발급 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/ops/account")
public class OpsIssueController {
    private final StaffIssueApiMapper mapper;
    private final IssueAdmin admins;

    // API-ACC-51 중앙 MASTER 발급
    @PostMapping("/central-masters")
    public ApiResponse<MasterResponse> master(CurrentUser user, @Valid @RequestBody MasterRequest request) {
        return ApiResponse.of(mapper.masterResponse(admins.execute(StaffHeaders.actor(user), mapper.master(request))));
    }

    // API-ACC-65 account 운영 담당자 발급
    @PostMapping("/operators")
    public ApiResponse<CentralResponse> operator(CurrentUser user, @Valid @RequestBody NumberedRequest request) {
        return ApiResponse.of(
                mapper.centralResponse(admins.execute(StaffHeaders.actor(user), mapper.operator(request))));
    }
}
