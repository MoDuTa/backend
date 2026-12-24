package com.moduta.gateway.session;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.*;
import reactor.core.publisher.Mono;

/** F-GWY-01 로그인이 필요한 요청 처리, F-GWY-04 서명 공개키 갱신 */
@HttpExchange("/internal/account")
public interface AccountClient {
    record Key(
            String keyId,
            String algorithm,
            String publicKey,
            String use,
            Instant validFrom,
            @Nullable Instant validUntil) {}

    record Keys(List<Key> keys, Instant issuedAt) {}

    record Identity(String accountId, String sessionId, long sessionVersion) {}

    record Session(
            String result,
            @Nullable String blockReason,
            String accountId,
            @Nullable String roleCode,
            @Nullable String tenantId,
            @Nullable String accountStatus,
            @Nullable String sessionId,
            @Nullable Long sessionVersion,
            @Nullable String sessionType,
            @Nullable Boolean isLogoutOnly,
            @Nullable Instant sessionAbsoluteExpiresAt,
            @Nullable Long loginStateVersion,
            @Nullable Long recordNo,
            @Nullable Boolean needsSourceCheck) {}

    @GetExchange("/signing-keys")
    Mono<ApiResponse<Keys>> keys(@RequestHeader("X-Request-ID") String requestId);

    @PostExchange("/session-checks")
    Mono<ApiResponse<Session>> check(@RequestHeader("X-Request-ID") String requestId, @RequestBody Identity identity);
}
