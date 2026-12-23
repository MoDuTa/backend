package com.moduta.gateway.session;

import static com.moduta.gateway.error.GatewayFailure.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.session.AccountClient.*;
import java.time.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/** F-GWY-01 로그인이 필요한 요청 처리. 사본으로 판정할 수 없으면 요청마다 원본을 확인한다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class SessionVerifier {
    private final AccessTokens tokens;
    private final ReactiveStringRedisTemplate redis;
    private final AccountClient account;
    private final ObjectMapper json;
    private final Clock clock;

    public Mono<VerifiedSession> verify(String authorization, String requestId) {
        return tokens.verify(authorization, requestId)
                .flatMap(id -> redis.opsForValue()
                        .get("account:session:" + id.accountId())
                        .timeout(Duration.ofMillis(250))
                        .map(value -> json.readValue(value, Session.class))
                        .onErrorResume(ex -> Mono.empty())
                        .flatMap(s -> verifySession(id, s, true))
                        .switchIfEmpty(Mono.defer(() -> checkSource(requestId, id))));
    }

    private Mono<VerifiedSession> checkSource(String requestId, Identity id) {
        return account.check(requestId, id)
                .timeout(Duration.ofSeconds(1))
                .map(r -> r.data())
                .onErrorMap(ex -> {
                    log.warn("세션 원본 확인 실패: {}", ex.getClass().getSimpleName());
                    return unavailable();
                })
                .flatMap(s -> verifySession(id, s, false))
                .switchIfEmpty(Mono.error(unavailable()));
    }

    // 빈 결과는 판정 불가다. 차단·불일치·만료는 원본을 다시 묻지 않도록 오류로 구분한다.
    private Mono<VerifiedSession> verifySession(Identity id, Session s, boolean cached) {
        if (Boolean.TRUE.equals(s.needsSourceCheck())) return Mono.empty();
        if ("BLOCKED".equals(s.result())) return Mono.error(new GatewayFailure(401, "SESSION_ENDED"));
        if (!"VALID".equals(s.result())
                || s.accountId() == null
                || s.accountId().isBlank()
                || s.sessionId() == null
                || s.sessionId().isBlank()
                || s.sessionVersion() == null
                || s.isLogoutOnly() == null
                || s.recordNo() == null
                || s.sessionAbsoluteExpiresAt() == null
                || s.accountStatus() == null
                || s.accountStatus().isBlank()
                || s.sessionType() == null
                || s.sessionType().isBlank()
                || s.roleCode() == null) return Mono.empty();
        UserRole role;
        try {
            role = UserRole.valueOf(s.roleCode());
        } catch (IllegalArgumentException ex) {
            return Mono.empty();
        }
        if ((role == UserRole.DRIVER || role == UserRole.TENANT_MASTER || role == UserRole.TENANT_GENERAL)
                && (s.tenantId() == null || s.tenantId().isBlank())) return Mono.empty();
        // 원본에도 버전이 없으면 해당 청구·알림 경로에서만 403으로 거절한다.
        if (cached && role == UserRole.BILLING_OPERATOR && s.loginStateVersion() == null) return Mono.empty();
        if (!id.accountId().equals(s.accountId())
                || !id.sessionId().equals(s.sessionId())
                || id.sessionVersion() != s.sessionVersion()
                || !clock.instant().isBefore(s.sessionAbsoluteExpiresAt()))
            return Mono.error(new GatewayFailure(401, "SESSION_ENDED"));
        return Mono.just(VerifiedSession.builder()
                .accountId(id.accountId())
                .roleCode(s.roleCode())
                .tenantId(s.tenantId())
                .accountStatus(s.accountStatus())
                .sessionId(id.sessionId())
                .sessionVersion(id.sessionVersion())
                .sessionType(s.sessionType())
                .isLogoutOnly(s.isLogoutOnly())
                .sessionAbsoluteExpiresAt(s.sessionAbsoluteExpiresAt())
                .loginStateVersion(s.loginStateVersion())
                .build());
    }
}
