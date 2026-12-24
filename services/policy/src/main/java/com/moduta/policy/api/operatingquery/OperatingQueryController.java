package com.moduta.policy.api.operatingquery;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.common.web.auth.TrustedRequest;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.operatingquery.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-POL-06 관리자 정책 이력, F-POL-14 사본 복구 */
@RestController
@RequiredArgsConstructor
public class OperatingQueryController {
    private final ListOperatingVersions versions;
    private final ReadOperatingVersion detail;
    private final ListOperatingChangeOrders orders;
    private final ReadOperatingSnapshot snapshot;
    private final CursorCodec cursors;

    // API-POL-10 관리자 지자체 정책 버전 목록
    @GetMapping("/admin/policy/policy-versions")
    public PageResponse<?> versions(
            CurrentUser user,
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable String tenantId) {
        Object[] scope = {"API-POL-10", Objects.toString(user.tenantId(), ""), status};
        var after = cursors.decode(cursor, String.class, scope);
        var rows = versions.execute(user, tenantId, status, size, after);
        var page = rows.subList(0, Math.min(rows.size(), size));
        return PageResponse.of(
                page,
                rows.size() > size
                        ? cursors.encode(page.getLast().path("versionId").asString(), scope)
                        : null,
                size);
    }

    // API-POL-11 관리자 지자체 정책 버전 상세
    @GetMapping("/admin/policy/policy-versions/{versionId}")
    public ApiResponse<?> version(CurrentUser user, @PathVariable String versionId) {
        return ApiResponse.of(detail.execute(user, versionId));
    }

    // API-POL-18 마지막 변경 순서 대조
    @AllowedCallers({RENTAL_REGIONAL, BILLING})
    @GetMapping("/internal/policy/change-orders")
    public ApiResponse<?> orders(
            HttpServletRequest request, @RequestParam(required = false) @Nullable String tenantId) {
        checkTenant(request, tenantId, true);
        return ApiResponse.of(orders.execute(tenantId));
    }

    // API-POL-19 운영 정책 사본 복구
    @AllowedCallers({RENTAL_REGIONAL, BILLING})
    @GetMapping("/internal/policy/tenants/{tenantId}/policy-snapshot")
    public ApiResponse<?> snapshot(HttpServletRequest request, @PathVariable String tenantId) {
        checkTenant(request, tenantId, false);
        return ApiResponse.of(snapshot.execute(tenantId));
    }

    private static void checkTenant(HttpServletRequest request, @Nullable String id, boolean orders) {
        var trusted = Objects.requireNonNull(TrustedRequest.find(request));
        if (trusted.caller() == RENTAL_REGIONAL) {
            if (trusted.tenantId() == null || !trusted.tenantId().value().equals(id))
                throw POL_TENANT_MISMATCH.failure();
        } else if (orders && id != null) throw POL_INVALID_INPUT.failure();
        if (id != null && !id.matches("(?!000)[0-9]{3}")) throw POL_INVALID_INPUT.failure();
    }
}
