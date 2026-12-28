package com.moduta.tenant.api.central;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.tenant.application.tenant.*;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** F-TNT-03 활성화·재개 요청, F-TNT-04 요청 처리, F-TNT-09 목록·상세 */
@RestController
@RequiredArgsConstructor
public class ActivationController {
    private final RequestActivation submit;
    private final DecideActivation decide;
    private final ActivationRequests requests;

    record Reason(String reason) {}

    record Rejection(@Nullable String rejectReason) {}

    record Document(@Nullable String documentNo, @Nullable LocalDate receivedOn) {}

    private static String local(CurrentUser user, boolean write) {
        if (user.role() != UserRole.TENANT_MASTER && (write || user.role() != UserRole.TENANT_GENERAL))
            throw TNT_FORBIDDEN.failure();
        if (user.tenantId() == null) throw TNT_TENANT_SCOPE_DENIED.failure();
        return user.tenantId().value();
    }

    private static @Nullable String readScope(String area, CurrentUser user) {
        if (area.equals("admin")) return local(user, false);
        if (user.role() != UserRole.CENTRAL_MASTER && user.role() != UserRole.CENTRAL_GENERAL)
            throw TNT_FORBIDDEN.failure();
        return null;
    }

    private static void own(CurrentUser user, String id) {
        TenantRegistration.id(id);
        if (!local(user, true).equals(id)) throw TNT_TENANT_SCOPE_DENIED.failure();
    }

    @PostMapping("/admin/tenant/tenants/{id}/readiness-checks")
    public @Nullable Object check(@PathVariable String id, CurrentUser user) {
        own(user, id);
        return submit.execute(new RequestActivation.Command(id, user.userId(), null), null)
                .body();
    }

    @PostMapping("/admin/tenant/tenants/{id}/activation-requests")
    public ResponseEntity<?> submit(
            @PathVariable String id, CurrentUser user, IdempotencyKey key, @RequestBody Reason reason) {
        own(user, id);
        var response = submit.execute(new RequestActivation.Command(id, user.userId(), reason.reason), key);
        return ResponseEntity.status(response.status()).body(response.body());
    }

    @GetMapping("/{area:admin|central}/tenant/activation-requests")
    public Object list(
            @PathVariable String area,
            CurrentUser user,
            @RequestParam(required = false) @Nullable String tenantId,
            @RequestParam(required = false) @Nullable String status,
            @RequestParam(required = false) @Nullable String requestType,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        String scope = readScope(area, user);
        if (scope != null && tenantId != null && !tenantId.equals(scope)) throw TNT_TENANT_SCOPE_DENIED.failure();
        return requests.execute(new ActivationRequests.ListQuery(
                area, scope == null ? tenantId : scope, status, requestType, cursor, size));
    }

    @GetMapping("/{area:admin|central}/tenant/activation-requests/{request}")
    public ApiResponse<?> detail(@PathVariable String area, CurrentUser user, @PathVariable String request) {
        return ApiResponse.of(requests.execute(new ActivationRequests.DetailQuery(readScope(area, user), request)));
    }

    @PostMapping("/admin/tenant/activation-requests/{request}/cancellations")
    public ApiResponse<?> cancel(@PathVariable String request, CurrentUser user) {
        return ApiResponse.of(decide.execute(new DecideActivation.Command(
                request, user.userId(), local(user, true), DecideActivation.Action.WITHDRAW, null, null, null)));
    }

    @PostMapping("/central/tenant/activation-requests/{request}/acceptances")
    public ApiResponse<?> accept(
            @PathVariable String request, CurrentUser user, @RequestBody(required = false) @Nullable Document doc) {
        TenantRegistration.master(user);
        return ApiResponse.of(decide.execute(new DecideActivation.Command(
                request,
                user.userId(),
                null,
                DecideActivation.Action.ACCEPT,
                null,
                doc == null ? null : doc.documentNo,
                doc == null ? null : doc.receivedOn)));
    }

    @PostMapping("/central/tenant/activation-requests/{request}/rejections")
    public ApiResponse<?> reject(
            @PathVariable String request, CurrentUser user, @RequestBody(required = false) @Nullable Rejection reason) {
        TenantRegistration.master(user);
        return ApiResponse.of(decide.execute(new DecideActivation.Command(
                request,
                user.userId(),
                null,
                DecideActivation.Action.REJECT,
                reason == null ? null : reason.rejectReason,
                null,
                null)));
    }
}
