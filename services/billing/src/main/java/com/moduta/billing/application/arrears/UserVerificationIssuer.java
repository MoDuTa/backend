package com.moduta.billing.application.arrears;

import com.moduta.billing.application.arrears.dto.UserVerification;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * F-BIL-09 3단계. 이 지자체의 관리자에게 보여 준 회원이라는 것을 account가 확인할 수 있게 서명한다(D-BIL-62). 형식은 API-ACC-42를 따른다.
 *
 * <p>서명 키가 없으면 이 값을 답하는 조회만 실패한다. 서비스가 뜨지 못하면 미납과 상관없는 구매와 대여까지 막힌다.
 */
@Component
public class UserVerificationIssuer {

    private static final String ALGORITHM = "HmacSHA256";
    private static final Duration LIFETIME = Duration.ofMinutes(5);
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

    private final JsonMapper json;
    private final byte[] key;

    public UserVerificationIssuer(JsonMapper json, @Value("${moduta.billing.user-verify-key:}") String key) {
        this.json = json;
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 이번에 보여 준 회원의 확인값을 만든다. 지금부터 5분 동안 쓸 수 있다.
     *
     * @throws IllegalStateException 서명 키가 없을 때
     */
    public UserVerification issue(String tenantId, List<String> userIds, Instant now) {
        if (key.length == 0) {
            throw new IllegalStateException("이용자 확인값의 서명 키가 없습니다: moduta.billing.user-verify-key");
        }
        OffsetDateTime expiresAt = now.plus(LIFETIME).atOffset(ZoneOffset.UTC);
        String claims =
                BASE64.encodeToString(json.writeValueAsBytes(new Claims(tenantId, userIds, FORMAT.format(expiresAt))));
        return new UserVerification(claims + "." + sign(claims), expiresAt);
    }

    private String sign(String claims) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return BASE64.encodeToString(mac.doFinal(claims.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("이용자 확인값에 서명하지 못했습니다", e);
        }
    }

    private record Claims(String tenantId, List<String> userIds, String expiresAt) {}
}
