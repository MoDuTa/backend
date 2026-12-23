package com.moduta.policy.api.document;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.document.ReadDocument;
import com.moduta.policy.application.document.ReadDocuments;
import com.moduta.policy.application.terms.AuditDeniedAccess;
import com.moduta.policy.application.terms.TermsChanges;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-POL-01 공개 문서 조회, F-POL-05 약관 변경, F-POL-06 관리자 약관 조회 */
@RestController
@RequiredArgsConstructor
public class DocumentController {
    private final ReadDocuments read;
    private final ReadDocument detail;
    private final AuditDeniedAccess denied;
    private final TermsChanges changes;
    private final CursorCodec cursors;
    private final IdempotentExecutor keys;

    @GetMapping("/policy/documents")
    public PageResponse<?> documents(
            @RequestParam String documentType,
            @RequestParam(defaultValue = "") String tenantId,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) @Nullable String cursor) {
        return page(false, documentType, tenantId, "", size, cursor);
    }

    @GetMapping("/policy/documents/{id}")
    public ApiResponse<?> document(@PathVariable String id) {
        return ApiResponse.of(detail.execute(id, null));
    }

    @GetMapping("/central/policy/terms-versions")
    public PageResponse<?> terms(
            CurrentUser user,
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) @Nullable String cursor) {
        authorize(user, "API-POL-06", false, null, null);
        return page(true, "TERMS", "", status, size, cursor);
    }

    private PageResponse<?> page(
            boolean admin, String type, String id, String status, int size, @Nullable String cursor) {
        Object[] scope = {admin, type, id, status};
        var after = cursors.decode(cursor, String.class, scope);
        var rows = read.execute(new ReadDocuments.Query(admin, type, id, status, size, after == null ? "" : after));
        var items = rows.subList(0, Math.min(rows.size(), size));
        return PageResponse.of(
                items,
                rows.size() > size
                        ? cursors.encode(items.getLast().get("versionId").asString(), scope)
                        : null,
                items.size());
    }

    @GetMapping("/central/policy/terms-versions/{id}")
    public ApiResponse<?> version(CurrentUser user, @PathVariable String id) {
        authorize(user, "API-POL-07", false, id, null);
        return ApiResponse.of(detail.execute(id, user));
    }

    @PostMapping("/central/policy/terms-change-reviews")
    public ApiResponse<?> review(CurrentUser user, @RequestBody TermsChanges.Command request) {
        authorize(user, "API-POL-08", true, null, request.targetReservationId());
        return ApiResponse.of(changes.execute(request, user.userId(), false));
    }

    @PostMapping("/central/policy/terms-changes")
    public ResponseEntity<?> save(CurrentUser user, IdempotencyKey key, @RequestBody TermsChanges.Command request) {
        authorize(user, "API-POL-09", true, null, request.targetReservationId());
        var response = keys.execute(
                "API-POL-09",
                key,
                request,
                () -> IdempotentResponse.confirmed(200, ApiResponse.of(changes.execute(request, user.userId(), true))));
        return ResponseEntity.status(response.status()).body(response.body());
    }

    private void authorize(
            CurrentUser user, String api, boolean edit, @Nullable String version, @Nullable String reservation) {
        if (user.role() != UserRole.CENTRAL_MASTER && (edit || user.role() != UserRole.CENTRAL_GENERAL)) {
            denied.execute(user, api, "ROLE_NOT_ALLOWED", version, reservation, null);
            throw POL_FORBIDDEN.failure();
        }
    }
}
