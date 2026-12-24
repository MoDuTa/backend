package com.moduta.tenant.api.central;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.tenant.application.tenant.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-TNT-01 지자체 등록, F-TNT-07 정보 수정, F-TNT-08 관리자 조회, F-TNT-16 MASTER 발급 */
@RestController
@RequiredArgsConstructor
public class TenantManagementController {
    private final TenantRegistration registry;
    private final RegisterTenant register;
    private final EditTenant edit;
    private final RequestMaster issue;
    private final InspectTenant inspect;
    private final ListTenantHistory history;
    private final IdempotentExecutor keys;
    private final CursorCodec cursors;

    @PostMapping("/central/tenant/duplicate-checks")
    public ApiResponse<?> check(CurrentUser user, @RequestBody TenantRegistration.Search request) {
        TenantRegistration.master(user);
        return ApiResponse.of(registry.compare(request));
    }

    @PostMapping("/central/tenant/tenants")
    public ResponseEntity<?> register(
            CurrentUser user, IdempotencyKey key, @RequestBody TenantRegistration.Form request) {
        TenantRegistration.master(user);
        var result = keys.execute(
                "API-TNT-13",
                key,
                request,
                () -> IdempotentResponse.confirmed(201, ApiResponse.of(register.execute(request, user.userId()))));
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @PatchMapping("/central/tenant/tenants/{id}")
    public ApiResponse<?> edit(
            @PathVariable String id, CurrentUser user, @RequestBody TenantRegistration.Form request) {
        TenantRegistration.master(user);
        return ApiResponse.of(edit.execute(id, request, user.userId()));
    }

    @PostMapping("/central/tenant/tenants/{id}/master-issuances")
    public ApiResponse<?> issue(@PathVariable String id, CurrentUser user, @RequestBody RequestMaster.Command request) {
        TenantRegistration.master(user);
        return ApiResponse.of(issue.execute(id, request, user.userId()));
    }

    private void scope(String area, String id, CurrentUser user) {
        TenantRegistration.id(id);
        if (area.equals("admin")) {
            if ((user.role() != UserRole.TENANT_MASTER && user.role() != UserRole.TENANT_GENERAL)
                    || user.tenantId() == null
                    || !id.equals(user.tenantId().value())) throw TNT_TENANT_SCOPE_DENIED.failure();
        } else if (user.role() != UserRole.CENTRAL_MASTER && user.role() != UserRole.CENTRAL_GENERAL)
            throw TNT_FORBIDDEN.failure();
    }

    @GetMapping("/{area:central|admin}/tenant/tenants/{id}")
    public ApiResponse<?> detail(@PathVariable String area, @PathVariable String id, CurrentUser user) {
        scope(area, id, user);
        return ApiResponse.of(inspect.execute(id, user.role()));
    }

    @GetMapping("/{area:central|admin}/tenant/tenants/{id}/operation-histories")
    public PageResponse<?> history(
            @PathVariable String area,
            @PathVariable String id,
            CurrentUser user,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size) {
        scope(area, id, user);
        Long after = cursors.decode(cursor, Long.class, id, area);
        if (size < 1 || size > 100 || (after != null && after < 1)) throw TNT_INVALID_INPUT.failure();
        var list = history.execute(id, after == null ? Long.MAX_VALUE : after, size);
        var items = list.subList(0, Math.min(size, list.size()));
        return PageResponse.of(
                items,
                list.size() > size
                        ? cursors.encode(items.getLast().get("historyId").asLong(), id, area)
                        : null,
                items.size());
    }
}
