package com.moduta.gateway.session;

import static com.moduta.gateway.error.GatewayFailure.*;

import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.session.AccountClient.*;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/** F-GWY-01 로그인이 필요한 요청 처리. 사본이 없거나 변경 중이면 요청마다 원본을 확인한다. */
@Component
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
                        .filter(s -> !Boolean.TRUE.equals(s.needsSourceCheck()) && s.result() != null)
                        .onErrorResume(ex -> Mono.empty())
                        .switchIfEmpty(Mono.defer(() -> account.check(requestId, id)
                                .timeout(Duration.ofSeconds(1))
                                .map(r -> r.data())
                                .switchIfEmpty(Mono.error(unavailable()))
                                .doOnError(ex -> org.slf4j.LoggerFactory.getLogger(SessionVerifier.class)
                                        .warn("세션 원본 확인 실패: {}", ex.getClass().getSimpleName()))
                                .onErrorMap(ex -> unavailable())))
                        .map(s -> {
                            if (!"VALID".equals(s.result())
                                    || !id.accountId().equals(s.accountId())
                                    || !id.sessionId().equals(s.sessionId())
                                    || !Long.valueOf(id.sessionVersion()).equals(s.sessionVersion())
                                    || s.isLogoutOnly() == null
                                    || s.recordNo() == null
                                    || s.sessionAbsoluteExpiresAt() == null
                                    || !clock.instant().isBefore(s.sessionAbsoluteExpiresAt())
                                    || s.accountStatus() == null
                                    || s.roleCode() == null
                                    || s.sessionType() == null
                                    || Boolean.TRUE.equals(s.needsSourceCheck()))
                                throw new GatewayFailure(401, "SESSION_ENDED");
                            return VerifiedSession.builder()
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
                                    .build();
                        }));
    }
}
