package com.moduta.gateway.limit;

import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.route.GatewayRules.Limit;
import com.moduta.gateway.route.GatewayRules.Match;
import com.moduta.gateway.session.VerifiedSession;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** F-GWY-02 공개 요청 처리와 F-GWY-01 로그인이 필요한 요청 처리의 인스턴스 공통 한도. */
@Component
public class RequestLimits {
    private static final DefaultRedisScript<Long> COUNT = new DefaultRedisScript<>("""
            local n=redis.call('INCR',KEYS[1])
            if n==1 then redis.call('EXPIRE',KEYS[1],ARGV[1]) end
            if n>tonumber(ARGV[2]) then return math.max(1,redis.call('TTL',KEYS[1])) end
            return 0
            """, Long.class);
    private final ReactiveStringRedisTemplate redis;
    private final ObjectMapper json;
    private final String key;

    public RequestLimits(
            ReactiveStringRedisTemplate redis, ObjectMapper json, @Value("${moduta.gateway.limit-key:}") String key) {
        this.redis = redis;
        this.json = json;
        this.key = key;
    }

    public Mono<Void> check(Match match, @Nullable VerifiedSession user, @Nullable String address, byte[] body) {
        var limit = match.limit();
        if (limit == Limit.NONE) return Mono.empty();
        if (limit == Limit.REAUTH) {
            if (user == null) return Mono.error(GatewayFailure.unauthorized());
            // D-GWY-28: 비밀번호 변경·탈퇴 신청·기존 수단 재인증·소셜 연결 해제가 회원별 한도를 공유한다.
            return count("reauth", user.accountId(), 60, 5);
        }
        if (limit == Limit.RENTAL && user != null)
            return count("rental", user.accountId(), 60, 10)
                    .onErrorResume(GatewayFailure.class, e -> e.getStatus() == 429 ? Mono.error(e) : Mono.empty());
        if (address == null || !address.matches("[0-9a-fA-F:.\\[\\]]+:[0-9]{1,5}"))
            return Mono.error(new GatewayFailure(503, "LIMIT_UNAVAILABLE"));
        String ip = address.substring(0, address.lastIndexOf(':')).toLowerCase(Locale.ROOT);
        boolean login = limit == Limit.LOGIN || limit == Limit.SOCIAL;
        String field = switch (limit) {
            case LOGIN -> "loginId";
            case CHALLENGE, PHONE -> "phone";
            case PREVIOUS_PHONE -> "previousPhone";
            case NEW_PHONE -> "newPhone";
            default -> "";
        };
        String group = switch (limit) {
            case LOGIN, SOCIAL -> "login";
            case PHONE, PREVIOUS_PHONE, NEW_PHONE -> match.pattern().getPatternString();
            default -> match.rule().id();
        };
        int seconds = login ? 60 : 600;
        return count(group, ip, seconds, 30).then(Mono.defer(() -> {
            if (field.isEmpty()) return Mono.empty();
            String target;
            try {
                var node = json.readTree(body);
                if (node == null) return Mono.empty();
                target = node.path(field).asString("").strip().toLowerCase(Locale.ROOT);
            } catch (JacksonException ex) {
                return Mono.empty();
            }
            if (!login) target = target.replaceAll("[\\s-]", "").replaceFirst("^\\+8210", "010");
            if (target.isBlank()) return Mono.empty();
            return count(group, ip + "|" + target, seconds, 5);
        }));
    }

    private String digest(String input) {
        if (key.isBlank()) throw new GatewayFailure(503, "LIMIT_UNAVAILABLE");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new GatewayFailure(503, "LIMIT_UNAVAILABLE");
        }
    }

    private Mono<Void> count(String group, String target, int seconds, int limit) {
        return Mono.defer(() -> redis.execute(
                                COUNT,
                                List.of("gateway:limit:" + group + ":" + digest(target)),
                                List.of(Integer.toString(seconds), Integer.toString(limit)))
                        .single())
                .timeout(Duration.ofSeconds(1))
                .onErrorMap(ex -> new GatewayFailure(503, "LIMIT_UNAVAILABLE"))
                .flatMap(ttl -> ttl > 0 ? Mono.error(new GatewayFailure(429, "RATE_LIMITED", ttl)) : Mono.empty());
    }
}
