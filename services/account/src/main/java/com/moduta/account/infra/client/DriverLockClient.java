package com.moduta.account.infra.client;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.PostExchange;

/** F-ACC-17·25 배송기사 계정 중지와 결과 재확인. API-FOP-35. */
public interface DriverLockClient {
    record Request(String stopRequestId, String requestType) {}

    record Decision(
            String stopRequestId,
            String driverId,
            String result,
            @Nullable String rejectCode,
            Integer activeSessionCount,
            Integer loadCount,
            Instant decidedAt) {}

    @PostExchange("/internal/field-ops/drivers/{driverId}/stop-locks")
    ApiResponse<Decision> check(
            @RequestHeader("X-Tenant-ID") String tenant,
            @PathVariable("driverId") String driver,
            @RequestHeader("Idempotency-Key") String stopId,
            @RequestBody Request request);
}
