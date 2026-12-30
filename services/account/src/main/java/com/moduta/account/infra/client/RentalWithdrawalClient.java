package com.moduta.account.infra.client;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.PostExchange;

/** F-ACC-09 시민 회원 탈퇴. API-RNT-51 탈퇴 잠금 */
public interface RentalWithdrawalClient {
    record Request(String userId, String withdrawalRequestId, Instant requestedAt) {}

    record Reply(
            String result,
            @Nullable String rejectCode,
            Boolean isFinal,
            @Nullable Instant lockedAt) {}

    @PostExchange("/internal/rental-history/withdrawal-locks")
    ApiResponse<Reply> lock(@RequestHeader("Idempotency-Key") String key, @RequestBody Request request);
}
