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
            if (!expires.isAfter(now) || expires.isAfter(now.plusSeconds(300))) return false;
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
