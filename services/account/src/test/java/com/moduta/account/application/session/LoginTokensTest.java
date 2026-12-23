package com.moduta.account.application.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.moduta.account.application.session.mapper.SessionResultMapper;
import com.moduta.account.config.SigningProperties;
import com.moduta.account.domain.SessionState;
import com.moduta.common.core.number.BusinessNumbers;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPairGenerator;
import java.time.*;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.*;

class LoginTokensTest {
    @Test
    @DisplayName("F-ACC-04 갱신 시 JWT와 응답의 만료 시각은 30분과 세션 절대 만료 중 이른 시각이다")
    void refreshExpiry() throws Exception {
        Instant now = Instant.parse("2026-12-23T10:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        var encoder = Base64.getEncoder();
        var key = new SigningProperties.PublicKeySpec(
                "fixture",
                encoder.encodeToString(pair.getPublic().getEncoded()),
                SigningProperties.Use.CURRENT,
                now.minusSeconds(60),
                null);
        var props =
                new SigningProperties(encoder.encodeToString(pair.getPrivate().getEncoded()), List.of(key));
        var signing = new SigningKeys(props, clock, mock(SessionResultMapper.class));
        var tokens = new LoginTokens(clock, mock(BusinessNumbers.class), signing);
        for (long remaining : List.of(300L, 1800L, 3600L)) {
            Instant absolute = now.plusSeconds(remaining);
            var state = SessionState.builder()
                    .accountId("user")
                    .roleCode("CITIZEN")
                    .status("ACTIVE")
                    .versions(new SessionState.Versions(1, 1, 1, 1))
                    .login(new SessionState.Login("sid", absolute, null))
                    .build();
            var result = tokens.refresh(state);
            var expected = remaining < 1800 ? absolute : now.plusSeconds(1800);
            assertThat(result.sessionAbsoluteExpiresAt()).isEqualTo(absolute);
            assertThat(result.accessExpiresAt()).isEqualTo(expected);
            assertThat(SignedJWT.parse(result.accessToken())
                            .getJWTClaimsSet()
                            .getExpirationTime()
                            .toInstant())
                    .isEqualTo(expected);
        }
    }
}
