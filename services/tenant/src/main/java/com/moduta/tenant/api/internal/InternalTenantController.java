package com.moduta.tenant.api.internal;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.*;
import com.moduta.tenant.api.internal.dto.*;
import com.moduta.tenant.api.internal.mapper.InternalTenantApiMapper;
import com.moduta.tenant.application.tenant.*;
import com.moduta.tenant.application.tenant.dto.*;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-TNT-14 지자체 최신 상태 확인, F-TNT-15 지자체 기본 정보 목록 조회, F-TNT-10 지자체 선택 목록·지도용 목록 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/tenant")
public class InternalTenantController {
    private final ListTenantOptions options;
    private final GetTenantStatus status;
    private final ListStatusHistory history;
    private final ListTenantInfo info;
    private final InternalTenantApiMapper mapper;
    private final Clock clock;

    private static @Nullable String scope(HttpServletRequest request, @Nullable String id) {
        if (id != null && !id.matches("[0-9]{3}")) throw TNT_INVALID_INPUT.failure();
        var trusted = Objects.requireNonNull(TrustedRequest.find(request));
        if (!trusted.caller().isRegional()) return null;
        if (trusted.tenantId() == null
                || (id != null && !trusted.tenantId().value().equals(id))) throw TNT_TENANT_SCOPE_DENIED.failure();
        return trusted.tenantId().value();
    }
    // API-TNT-29 지자체 최신 상태 확인
    @GetMapping("/tenants/{tenantId}/status")
    @AllowedCallers({
        RENTAL_REGIONAL,
        FIELD_OPS,
        REPORT,
        PREDICTION,
        BIKE,
        STATION,
        INTEGRATION,
        BILLING,
        MILEAGE,
        STATISTICS,
        POLICY,
        ACCOUNT
    })
    public ApiResponse<TenantStatusResponse> getStatus(
            @PathVariable String tenantId,
            @RequestParam(required = false) @Nullable Long reservationNo,
            HttpServletRequest request) {
        scope(request, tenantId);
        if (reservationNo != null && reservationNo < 1) throw TNT_INVALID_INPUT.failure();
        return ApiResponse.of(mapper.toResponse(status.execute(tenantId, reservationNo)));
    }
    // API-TNT-30 지자체 기본 정보 목록 조회
    @GetMapping("/tenants")
    @AllowedCallers({POLICY, STATISTICS, BILLING, STATION})
    public ApiResponse<TenantInfoListResponse> listInfo(
            @RequestParam(required = false) @Nullable String tenantId, HttpServletRequest request) {
        return ApiResponse.of(mapper.toResponse(info.execute(scope(request, tenantId))));
    }
    // API-TNT-31 실제 상태 변경 이력 제공
    @GetMapping("/tenants/{tenantId}/status-histories")
    @AllowedCallers({STATISTICS, MILEAGE, FIELD_OPS})
    public ApiResponse<ListStatusHistory.Result> histories(
            @PathVariable String tenantId,
            @RequestParam(required = false) @Nullable Long afterAppliedNo,
            @RequestParam(required = false) @Nullable OffsetDateTime from,
            @RequestParam(required = false) @Nullable OffsetDateTime to,
            HttpServletRequest request) {
        scope(request, tenantId);
        return ApiResponse.of(history.execute(tenantId, afterAppliedNo, from, to));
    }

    // API-TNT-32 policy용 활성 전체 조회
    @GetMapping("/selectable-tenants")
    @AllowedCallers(POLICY)
    public ApiResponse<SelectableListResponse> listSelectable() {
        var rows = options.execute(ListTenantOptions.Purpose.SELECT).stream()
                .map(x -> SelectableTenantResult.builder()
                        .tenantId(x.getTenantId())
                        .tenantName(x.getTenantName())
                        .build())
                .toList();
        return ApiResponse.of(mapper.toResponse(SelectableListResult.builder()
                .tenants(rows)
                .totalCount(rows.size())
                .checkedAt(clock.instant())
                .build()));
    }
}
