package com.moduta.account.api.ops;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.application.staff.StaffScope.OPERATORS;

import com.moduta.account.api.StaffPages;
import com.moduta.account.api.mapper.StaffLookupMapper;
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
@RequestMapping("/ops/account/operators")
public class OpsStaffLookupController {
    private final StaffPages pages;
    private final InspectStaff inspect;
    private final StaffLookupMapper mapper;

    // API-ACC-66 account 운영 담당자 목록
    @GetMapping
    public PageResponse<StaffLookupMapper.Summary> operators(
            CurrentUser user, @RequestParam Map<String, String> query) {
        return pages.page(actor(user), OPERATORS, query, mapper::summary);
    }

    // API-ACC-67 account 운영 담당자 상세
    @GetMapping("/{accountId}")
    public ApiResponse<StaffLookupMapper.Operator> operator(CurrentUser user, @PathVariable String accountId) {
        return ApiResponse.of(mapper.operator(inspect.execute(actor(user), OPERATORS, accountId)));
    }
}
