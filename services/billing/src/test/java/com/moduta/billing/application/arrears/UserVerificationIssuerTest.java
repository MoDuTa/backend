package com.moduta.billing.application.arrears;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class UserVerificationIssuerTest {

    @Test
    @DisplayName("API-BIL-11 서명 키가 없으면 확인할 수 없는 값을 만들지 않고 실패한다")
    void refusesWithoutKey() {
        UserVerificationIssuer issuer = new UserVerificationIssuer(new JsonMapper(), "");

        assertThatIllegalStateException().isThrownBy(() -> issuer.issue("001", List.of("U1"), Instant.EPOCH));
    }
}
