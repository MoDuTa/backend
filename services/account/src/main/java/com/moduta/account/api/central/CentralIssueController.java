package com.moduta.account.api.central;

import static com.moduta.account.domain.AccountError.ACC_ROLE_NOT_ISSUABLE;

import com.moduta.account.api.StaffHeaders;
import com.moduta.account.api.dto.StaffIssue.*;
import com.moduta.account.api.mapper.StaffIssueApiMapper;
import com.moduta.account.application.staff.IssueAdmin;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import jakarta.validation.Valid;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-11 관리자 계정 발급 */
@RestController
@RequiredArgsConstructor
public class CentralIssueController {
    private final StaffIssueApiMapper mapper;
    private final IssueAdmin admins;

    // API-ACC-43 중앙 GENERAL·청구 운영 담당자 발급
    @PostMapping("/central/account/admins")
    public ApiResponse<CentralResponse> issue(CurrentUser user, @Valid @RequestBody CentralRequest request) {
        if (!Set.of("CENTRAL_GENERAL", "BILLING_OPERATOR").contains(request.getRoleCode()))
            throw ACC_ROLE_NOT_ISSUABLE.failure();
        return ApiResponse.of(
                mapper.centralResponse(admins.execute(StaffHeaders.actor(user), mapper.central(request))));
    }
}
