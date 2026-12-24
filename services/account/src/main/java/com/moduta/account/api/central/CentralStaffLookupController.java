package com.moduta.account.api.central;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.application.staff.StaffScope.CENTRAL;

import com.moduta.account.api.StaffPages;
import com.moduta.account.api.mapper.StaffLookupMapper;
import com.moduta.account.application.staff.FindTenantMaster;
import com.moduta.account.application.staff.InspectStaff;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-12 관리자 계정 조회. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/central/account")
public class CentralStaffLookupController {
    private final StaffPages pages;
    private final InspectStaff inspect;
    private final FindTenantMaster master;
    private final StaffLookupMapper mapper;

    // API-ACC-44 관리자 목록(중앙)
    @GetMapping("/admins")
    public PageResponse<StaffLookupMapper.CentralSummary> admins(
            CurrentUser user, @RequestParam Map<String, String> query) {
        return pages.page(actor(user), CENTRAL, query, mapper::centralSummary);
    }

    // API-ACC-45 관리자 상세(중앙)
    @GetMapping("/admins/{accountId}")
    public ApiResponse<StaffLookupMapper.Admin> admin(CurrentUser user, @PathVariable String accountId) {
        return ApiResponse.of(mapper.admin(inspect.execute(actor(user), CENTRAL, accountId)));
    }

    // API-ACC-46 지자체 상세용 지자체 MASTER 조회
    @GetMapping("/tenant-masters/{tenantId}")
    public ApiResponse<FindTenantMaster.Result> master(CurrentUser user, @PathVariable String tenantId) {
        return ApiResponse.of(master.execute(actor(user), tenantId));
    }
}
