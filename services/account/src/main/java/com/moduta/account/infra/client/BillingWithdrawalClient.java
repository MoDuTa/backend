package com.moduta.account.infra.client;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.PostExchange;

/** F-ACC-09 시민 회원 탈퇴. API-BIL-23 탈퇴 잠금 */
public interface BillingWithdrawalClient {
    record Request(String userId, String withdrawalRequestId, Instant acceptedAt) {}

    record Block(String reason, Integer count) {}

    record Reply(
            String result,
            @Nullable String lockStatus,
            @Nullable Integer remainingPassCount,
            @Nullable List<Block> blocks) {}

    @PostExchange("/internal/billing/withdrawal-locks")
    ApiResponse<Reply> lock(@RequestHeader("Idempotency-Key") String key, @RequestBody Request request);
}
