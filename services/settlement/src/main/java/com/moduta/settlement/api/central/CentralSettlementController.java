package com.moduta.settlement.api.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.response.PageSlice;
import com.moduta.settlement.api.central.dto.MonthlySettlementResponse;
import com.moduta.settlement.api.central.dto.MonthlySettlementSummaryResponse;
import com.moduta.settlement.api.central.mapper.CentralSettlementApiMapper;
import com.moduta.settlement.application.monthly.GetMonthlySettlementSummary;
import com.moduta.settlement.application.monthly.ListMonthlySettlements;
import com.moduta.settlement.application.monthly.dto.GetMonthlySettlementSummaryCommand;
import com.moduta.settlement.application.monthly.dto.ListMonthlySettlementsCommand;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementResult;
import com.moduta.settlement.domain.monthly.SettlementStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F-SET-02 중앙 지자체별 월 정산 조회. 중앙 MASTER·GENERAL만 쓰고, 역할은 Gateway가 확인한다.
 *
 * <p>정산월이 빠진 요청은 빈 값으로 받아 기간 오류로 답한다.
 */
@RestController
@RequestMapping("/central/settlement/monthly-settlements")
@RequiredArgsConstructor
public class CentralSettlementController {

    private static final String TENANT_ID = "[0-9]{3}";
    private static final int MAX_SIZE = 200;
    private static final String DEFAULT_SIZE = "50";

    private final ListMonthlySettlements listMonthlySettlements;
    private final GetMonthlySettlementSummary getMonthlySettlementSummary;
    private final CentralSettlementApiMapper mapper;

    /** API-SET-02 중앙 지자체별 월 정산 목록 조회 */
    @GetMapping
    public PageResponse<MonthlySettlementResponse> listMonthlySettlements(
            @RequestParam(defaultValue = "") String fromMonth,
            @RequestParam(defaultValue = "") String toMonth,
            @RequestParam(required = false) @Nullable @Pattern(regexp = TENANT_ID) String tenantId,
            @RequestParam(required = false) @Nullable SettlementStatus status,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size) {
        PageSlice<MonthlySettlementResult, String> page =
                listMonthlySettlements.execute(ListMonthlySettlementsCommand.builder()
                        .fromMonth(fromMonth)
                        .toMonth(toMonth)
                        .tenantId(tenantId)
                        .status(status)
                        .cursor(cursor)
                        .size(size)
                        .build());
        return PageResponse.of(page.map(mapper::toResponse).items(), page.nextKey(), page.size());
    }

    /** API-SET-03 중앙 월 정산 합계 조회 */
    @GetMapping("/summary")
    public ApiResponse<MonthlySettlementSummaryResponse> getSummary(
            @RequestParam(defaultValue = "") String fromMonth,
            @RequestParam(defaultValue = "") String toMonth,
            @RequestParam(required = false) @Nullable @Pattern(regexp = TENANT_ID) String tenantId,
            @RequestParam(required = false) @Nullable SettlementStatus status) {
        return ApiResponse.of(
                mapper.toResponse(getMonthlySettlementSummary.execute(GetMonthlySettlementSummaryCommand.builder()
                        .fromMonth(fromMonth)
                        .toMonth(toMonth)
                        .tenantId(tenantId)
                        .status(status)
                        .build())));
    }
}
