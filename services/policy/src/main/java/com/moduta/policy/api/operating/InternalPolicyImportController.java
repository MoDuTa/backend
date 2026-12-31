package com.moduta.policy.api.operating;

import static com.moduta.common.core.service.ServiceModule.INTEGRATION;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.policy.application.operating.ReceivePolicyImport;
import com.moduta.policy.domain.PolicyIds;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-POL-18 기존 정책 초안 접수 */
@RestController
@RequiredArgsConstructor
public class InternalPolicyImportController {
    private final ReceivePolicyImport receive;

    // API-POL-20 기존 정책 초안 접수
    @AllowedCallers(INTEGRATION)
    @PostMapping("/internal/policy/imports")
    public ResponseEntity<?> receivePolicyImport(
            IdempotencyKey key, @RequestHeader(ModutaHeaders.REQUEST_ID) String requestId, @RequestBody JsonNode body) {
        PolicyIds.requireValid(requestId);
        var response = receive.execute(key, body);
        return ResponseEntity.status(response.status()).body(response.body());
    }
}
