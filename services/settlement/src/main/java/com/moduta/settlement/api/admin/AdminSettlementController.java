package com.moduta.settlement.api.admin;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.settlement.api.admin.dto.TenantMonthlySettlementResponse;
import com.moduta.settlement.api.admin.mapper.AdminSettlementApiMapper;
import com.moduta.settlement.application.monthly.ListTenantMonthlySettlements;
import com.moduta.settlement.application.monthly.dto.ListTenantMonthlySettlementsCommand;
import com.moduta.settlement.domain.SettlementErrorCode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F-SET-01 지자체 정산 내역 조회. 지자체 MASTER·GENERAL만 쓰고, 역할은 Gateway가 확인한다.
 *
 * <p>대상 지자체는 요청 값이 아니라 요청한 사람의 소속으로 정한다. 정산월이 빠진 요청은 빈 값으로 받아 기간 오류로 답한다.
 */
@RestController
@RequestMapping("/admin/settlement")
@RequiredArgsConstructor
public class AdminSettlementController {

    private final ListTenantMonthlySettlements listTenantMonthlySettlements;
    private final AdminSettlementApiMapper mapper;

    /** API-SET-01 지자체 월 정산 조회 */
    @GetMapping("/monthly-settlements")
    public ApiResponse<List<TenantMonthlySettlementResponse>> listMonthlySettlements(
            @RequestParam(defaultValue = "") String fromMonth,
            @RequestParam(defaultValue = "") String toMonth,
            CurrentUser user) {
        return ApiResponse.of(listTenantMonthlySettlements
                .execute(ListTenantMonthlySettlementsCommand.builder()
                        .tenantId(tenantOf(user))
                        .fromMonth(fromMonth)
                        .toMonth(toMonth)
                        .build())
                .stream()
                .map(mapper::toResponse)
                .toList());
    }

    private static String tenantOf(CurrentUser user) {
        if (user.tenantId() == null) {
            throw new BusinessException(SettlementErrorCode.SET_FORBIDDEN);
        }
        return user.tenantId().value();
    }
}
