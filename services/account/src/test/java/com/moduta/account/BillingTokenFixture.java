package com.moduta.account;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-21 지자체 이용자 최소 정보 제공. API-BIL-11·12의 이용자 확인값을 발급한다. */
record BillingTokenFixture(JsonMapper json) {
    static final String KEY = UUID.randomUUID().toString();

    String sign(String tenant, List<String> ids, Instant expiry) throws Exception {
        var b64 = Base64.getUrlEncoder().withoutPadding();
        String input = b64.encodeToString(
                json.writeValueAsBytes(Map.of("userIds", ids, "expiresAt", expiry.toString(), "tenantId", tenant)));
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return input + "." + b64.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.US_ASCII)));
    }
}
