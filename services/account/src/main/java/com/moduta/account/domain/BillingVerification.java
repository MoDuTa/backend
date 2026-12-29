package com.moduta.account.domain;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-21 지자체 이용자 최소 정보 제공. Billing이 보낸 첫 부분을 다시 직렬화하지 않는다. */
@Component
public class BillingVerification {
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(5);
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

    private final JsonMapper json;
    private final byte[] key;

    public BillingVerification(JsonMapper json, @Value("${moduta.account.user-verify-key:}") String key) {
        this.json = json;
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    public boolean permits(String token, String tenant, List<String> requested, Instant now) {
        if (key.length == 0) return false;
        int dot = token.indexOf('.');
        if (dot <= 0 || dot != token.lastIndexOf('.') || token.contains("=")) return false;
        try {
            String input = token.substring(0, dot);
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] actual = mac.doFinal(input.getBytes(StandardCharsets.US_ASCII));
            if (!MessageDigest.isEqual(
                    Base64.getUrlEncoder().withoutPadding().encode(actual),
                    token.substring(dot + 1).getBytes(StandardCharsets.UTF_8))) return false;
            var payload = json.readTree(Base64.getUrlDecoder().decode(input));
            if (!tenant.equals(payload.path("tenantId").asString(""))
                    || !payload.path("tenantId").isString()
                    || !payload.path("userIds").isArray()) return false;
            var expires =
                    OffsetDateTime.parse(payload.path("expiresAt").asString("")).toInstant();
            // 시계 차이는 미래 상한에만 반영하고, 서명된 만료 시각부터는 즉시 거절한다.
            Instant latestExpiry = now.plus(TOKEN_LIFETIME).plus(CLOCK_SKEW);
            if (!expires.isAfter(now) || expires.isAfter(latestExpiry)) return false;
            Set<String> ids = new HashSet<>();
            for (var item : payload.path("userIds")) {
                if (!item.isString()) return false;
                ids.add(item.asString());
            }
            return ids.containsAll(requested);
        } catch (IllegalArgumentException | DateTimeException | JacksonException invalid) {
            return false;
        } catch (GeneralSecurityException unavailable) {
            throw AccountError.ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }
}
