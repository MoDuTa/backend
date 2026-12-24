package com.moduta.policy.api.operating;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.operating.ChangeOperatingPolicy;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-POL-07 지자체 운영 정책 등록·예약 관리 */
@RestController
@RequiredArgsConstructor
public class OperatingChangeController {
    private final ChangeOperatingPolicy change;

    // API-POL-12 지자체 운영 정책 변경 검토
    @PostMapping("/admin/policy/policy-change-reviews")
    public ResponseEntity<?> review(
            CurrentUser user,
            @RequestBody JsonNode request,
            @RequestParam(required = false) @Nullable String tenantId) {
        var response = change.execute(user, request, tenantId, null);
        return ResponseEntity.status(response.status()).body(response.body());
    }

    // API-POL-13 지자체 운영 정책 변경 저장
    @PostMapping("/admin/policy/policy-changes")
    public ResponseEntity<?> save(
            CurrentUser user,
            @RequestBody JsonNode request,
            IdempotencyKey key,
            @RequestParam(required = false) @Nullable String tenantId) {
        var response = change.execute(user, request, tenantId, key);
        return ResponseEntity.status(response.status()).body(response.body());
    }
}
