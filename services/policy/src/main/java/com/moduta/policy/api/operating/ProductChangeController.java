package com.moduta.policy.api.operating;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.operating.ChangePassProducts;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-POL-08 이용권 상품 일괄 변경 */
@RestController
@RequiredArgsConstructor
public class ProductChangeController {
    private final ChangePassProducts change;

    // API-POL-14 이용권 상품 변경 검토
    @PostMapping("/admin/policy/product-change-reviews")
    public ResponseEntity<?> review(
            CurrentUser user,
            @RequestBody JsonNode request,
            @RequestParam(required = false) @Nullable String tenantId) {
        var response = change.execute(user, request, tenantId, null);
        return ResponseEntity.status(response.status()).body(response.body());
    }

    // API-POL-15 이용권 상품 변경 저장
    @PostMapping("/admin/policy/product-changes")
    public ResponseEntity<?> save(
            CurrentUser user,
            @RequestBody JsonNode request,
            IdempotencyKey key,
            @RequestParam(required = false) @Nullable String tenantId) {
        var response = change.execute(user, request, tenantId, key);
        return ResponseEntity.status(response.status()).body(response.body());
    }
}
