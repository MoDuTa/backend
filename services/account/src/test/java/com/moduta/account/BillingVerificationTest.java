package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.account.domain.BillingVerification;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-21 지자체 이용자 최소 정보 제공. 고정한 Account DB 시각으로 확인값을 검증한다. */
class BillingVerificationTest {
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final List<String> USERS = List.of("1001");
    private final JsonMapper json = JsonMapper.builder().build();
    private final BillingTokenFixture billing = new BillingTokenFixture(json);
    private final BillingVerification verification = new BillingVerification(json, BillingTokenFixture.KEY);

    @Test
    @DisplayName("F-ACC-21 E1 서명 키 설정이 비어 있으면 유효한 이용자 확인값도 거절한다")
    void missingVerificationKey() throws Exception {
        String token = billing.sign("001", USERS, NOW.plusSeconds(300));
        assertThat(verification.permits(token, "001", USERS, NOW)).isTrue();
        assertThat(new BillingVerification(json, "").permits(token, "001", USERS, NOW))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {200, -200})
    @DisplayName("F-ACC-21 Billing 또는 Account 시계가 0.2초 앞서고 전달에 0.1초 걸린 확인값을 허용한다")
    void clockSkew(long billingOffsetMillis) throws Exception {
        Instant issuedAt = NOW.minusMillis(100).plusMillis(billingOffsetMillis);
        String token = billing.sign("001", USERS, issuedAt.plusSeconds(300));
        assertThat(verification.permits(token, "001", USERS, NOW)).isTrue();
    }

    @Test
    @DisplayName("F-ACC-21 E1 잔여 시간이 정확히 330초이면 허용하고 1나노초라도 넘으면 거절한다")
    void futureLimit() throws Exception {
        Instant limit = NOW.plusSeconds(330);
        assertThat(verification.permits(billing.sign("001", USERS, limit), "001", USERS, NOW))
                .isTrue();
        assertThat(verification.permits(billing.sign("001", USERS, limit.plusNanos(1)), "001", USERS, NOW))
                .isFalse();
    }

    @Test
    @DisplayName("F-ACC-21 E1 만료 직전까지만 허용하고 만료 정각과 직후에는 거절한다")
    void expiry() throws Exception {
        String token = billing.sign("001", USERS, NOW);
        assertThat(verification.permits(token, "001", USERS, NOW.minusNanos(1))).isTrue();
        assertThat(verification.permits(token, "001", USERS, NOW)).isFalse();
        assertThat(verification.permits(token, "001", USERS, NOW.plusNanos(1))).isFalse();
    }
}
