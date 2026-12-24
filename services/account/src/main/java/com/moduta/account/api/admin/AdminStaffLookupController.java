package com.moduta.account.api.admin;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.application.staff.StaffScope.*;

import com.moduta.account.api.StaffPages;
import com.moduta.account.api.mapper.StaffLookupMapper;
import com.moduta.account.application.staff.InspectStaff;
import com.moduta.account.application.staff.StaffRow;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/account")
public class AdminStaffLookupController {
    private final StaffPages pages;
    private final InspectStaff inspect;
    private final StaffLookupMapper mapper;

    // API-ACC-28 관리자 목록(지자체)
    @GetMapping("/admins")
    public PageResponse<StaffLookupMapper.Summary> admins(CurrentUser user, @RequestParam Map<String, String> query) {
        return pages.page(actor(user), LOCAL, query, mapper::summary);
    }

    // API-ACC-29 관리자 상세(지자체)
    @GetMapping("/admins/{accountId}")
    public ApiResponse<StaffLookupMapper.Admin> admin(CurrentUser user, @PathVariable String accountId) {
        return ApiResponse.of(mapper.admin(inspect.execute(actor(user), LOCAL, accountId)));
    }

    // API-ACC-34 배송기사 목록
    @GetMapping("/drivers")
    public PageResponse<StaffLookupMapper.DriverSummary> drivers(
            CurrentUser user, @RequestParam Map<String, String> query) {
        return pages.page(actor(user), DRIVERS, query, mapper::driverSummary);
    }

    // API-ACC-35 배송기사 상세
    @GetMapping("/drivers/{driverId}")
    public ApiResponse<StaffLookupMapper.Driver> driver(CurrentUser user, @PathVariable String driverId) {
        return ApiResponse.of(mapper.driver(inspect.execute(actor(user), DRIVERS, driverId)));
    }

    public record StopResult(StaffRow.@Nullable Stop data) {}

    // API-ACC-36 배송기사 중지 요청 결과
    @GetMapping("/drivers/{driverId}/stop-result")
    public StopResult result(CurrentUser user, @PathVariable String driverId) {
        return new StopResult(inspect.execute(actor(user), DRIVERS, driverId).lastStopRequest());
    }
}
