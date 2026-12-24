package com.moduta.account.api.admin;

import com.moduta.account.api.StaffHeaders;
import com.moduta.account.api.dto.StaffIssue.*;
import com.moduta.account.api.mapper.StaffIssueApiMapper;
import com.moduta.account.application.staff.IssueAdmin;
import com.moduta.account.application.staff.IssueDriver;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-11 관리자 계정 발급, F-ACC-14 배송기사 계정 발급 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/account")
public class AdminIssueController {
    private final StaffIssueApiMapper mapper;
    private final IssueAdmin admins;
    private final IssueDriver drivers;

    // API-ACC-27 지자체 GENERAL 발급
    @PostMapping("/admins")
    public ApiResponse<AdminResponse> general(CurrentUser user, @Valid @RequestBody NumberedRequest request) {
        return ApiResponse.of(mapper.adminResponse(admins.execute(StaffHeaders.actor(user), mapper.general(request))));
    }

    // API-ACC-33 배송기사 발급
    @PostMapping("/drivers")
    public ApiResponse<DriverResponse> driver(CurrentUser user, @Valid @RequestBody DriverRequest request) {
        return ApiResponse.of(mapper.driverResponse(drivers.execute(StaffHeaders.actor(user), mapper.driver(request))));
    }
}
