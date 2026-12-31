package com.moduta.policy.api.operating;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.operating.ConfirmPolicyImport;
import com.moduta.policy.application.operating.ReadPolicyImport;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-POL-17 이관 정책 검토·확정 */
@RestController
@RequiredArgsConstructor
public class ImportReviewController {
    private final ReadPolicyImport read;
    private final ConfirmPolicyImport confirm;

    @GetMapping("/admin/policy/imports/latest")
    public ApiResponse<?> latest(CurrentUser user, @RequestParam(required = false) @Nullable String tenantId) {
        return ApiResponse.of(read.execute(user, tenantId));
    }

    @PostMapping("/admin/policy/import-confirmations")
    public ResponseEntity<?> confirm(
            CurrentUser user,
            @RequestParam(required = false) @Nullable String tenantId,
            @RequestBody JsonNode request,
            IdempotencyKey key) {
        var response = confirm.execute(user, tenantId, request, key);
        return ResponseEntity.status(response.status()).body(response.body());
    }
}
