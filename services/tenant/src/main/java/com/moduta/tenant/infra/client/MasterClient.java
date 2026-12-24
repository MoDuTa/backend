package com.moduta.tenant.infra.client;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestBody;

/** F-TNT-16 지자체 MASTER 발급·재요청 */
public interface MasterClient {
    record Request(String tenantId, String managerName, String requesterId) {}

    record Result(
            String result,
            String accountId,
            String loginId,
            @Nullable String temporaryPassword,
            @Nullable Instant temporaryExpiresAt) {
        @Override
        public String toString() {
            return "Master[" + result + "]";
        }
    }

    @org.springframework.web.service.annotation.PostExchange("/internal/account/tenant-masters")
    ApiResponse<Result> issue(@RequestBody Request request);
}
