package com.moduta.simulator.domain.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.domain.SimulatorErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SessionProofTest {

    /** API-SIM-15의 요청 예시. 세션 키는 공유 샘플 {@code permit.RENT}의 것이다. */
    private static final String PROOF = "oKGio6SlpqeoqaqrrK2ur9tE0JNwe67P18S08/kqmVPIhsN4oqmttyxJATo/UCxs";

    private static final String RENTAL_ID = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    @Test
    @DisplayName("D-SIM-27 API-SIM-15 예시의 요청 증명을 그 세션 키로 확인한다")
    void verifiesSpecExample() {
        SessionProof proof = SessionProof.decode(PROOF);

        assertThat(proof.isMadeWith(TestRental.SESSION_KEY, SessionRequestType.TEMP_UNLOCK, RENTAL_ID))
                .isTrue();
        assertThat(proof.isMadeWith(TestRental.sequence(1), SessionRequestType.TEMP_UNLOCK, RENTAL_ID))
                .isFalse();
        assertThat(proof.isMadeWith(TestRental.SESSION_KEY, SessionRequestType.SESSION_END, RENTAL_ID))
                .isFalse();
        assertThat(proof.isMadeWith(TestRental.SESSION_KEY, SessionRequestType.TEMP_UNLOCK, "other"))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "AAAA", "oKGio6SlpqeoqaqrrK2ur9tE0JNwe67P18S08/kqmVPIhsN4oqmttyxJATo/UC-_"})
    @DisplayName("API-SIM-15 요청 증명이 Base64가 아니거나 48바이트가 아니면 SIM_INVALID_REQUEST다")
    void rejectsWrongFormat(String proof) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> SessionProof.decode(proof))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_INVALID_REQUEST));
    }
}
