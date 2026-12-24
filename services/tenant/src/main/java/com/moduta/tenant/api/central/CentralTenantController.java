package com.moduta.tenant.api.central;

import static com.moduta.tenant.domain.TenantError.TNT_INVALID_INPUT;

import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.tenant.api.central.dto.TenantSummaryResponse;
import com.moduta.tenant.api.central.mapper.CentralTenantApiMapper;
import com.moduta.tenant.application.tenant.ListTenants;
import com.moduta.tenant.application.tenant.dto.ListTenantsCommand;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-TNT-08 지자체 목록·상세(관리자) */
@RestController
@RequiredArgsConstructor
public class CentralTenantController {
    private final ListTenants list;
    private final CentralTenantApiMapper mapper;
    private final CursorCodec cursors;
    // API-TNT-14 지자체 목록
    @GetMapping("/central/tenant/tenants")
    public PageResponse<TenantSummaryResponse> listTenants(
            @RequestParam(required = false) @Nullable String operationStatus,
            @RequestParam(required = false) @Nullable String hasPendingRequest,
            @RequestParam(required = false) @Nullable String keyword,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        if (size < 1
                || size > 100
                || (operationStatus != null && !operationStatus.matches("REGISTERED|READY|ACTIVE|PAUSED|ENDED"))
                || (keyword != null && (keyword.isBlank() || keyword.length() > 50))
                || (hasPendingRequest != null && !hasPendingRequest.matches("true|false")))
            throw TNT_INVALID_INPUT.failure();
        Object[] filters = {operationStatus, hasPendingRequest, keyword};
        String after = cursors.decode(cursor, String.class, filters);
        if (after != null && !after.matches("[0-9]{3}")) throw TNT_INVALID_INPUT.failure();
        var page = list.execute(ListTenantsCommand.builder()
                        .operationStatus(operationStatus)
                        .keyword(keyword)
                        .hasPendingRequest(hasPendingRequest == null ? null : Boolean.valueOf(hasPendingRequest))
                        .size(size)
                        .after(after == null ? "" : after)
                        .build())
                .map(mapper::toResponse);
        return PageResponse.of(
                page.items(),
                cursors.encode(page.nextKey(), filters),
                page.items().size());
    }
}
