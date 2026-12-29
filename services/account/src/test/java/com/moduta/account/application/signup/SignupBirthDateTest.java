package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;
import static org.assertj.core.api.Assertions.*;

import com.moduta.common.core.error.BusinessException;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** F-ACC-01 시민 전화번호 회원가입 */
class SignupBirthDateTest {
    private static final Instant MIDNIGHT = Instant.parse("2028-02-28T15:00:00Z");

    @Test
    @DisplayName("F-ACC-01 D-ACC-92 한국 시간 자정부터 윤일을 오늘로 허용한다")
    void allowsLeapDayFromSeoulMidnight() {
        assertThat(SignupCitizen.signupBirthDate("2028-02-28", MIDNIGHT.minusSeconds(1)))
                .isEqualTo("2028-02-28");
        assertThat(SignupCitizen.signupBirthDate("2028-02-29", MIDNIGHT)).isEqualTo("2028-02-29");
        assertThat(SignupCitizen.signupBirthDate("2000-02-29", MIDNIGHT)).isEqualTo("2000-02-29");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2028-02-29", "2099-01-01", "1900-02-29"})
    @DisplayName("F-ACC-01 E8 한국 시간 23시 59분 59초에 내일·먼 미래·없는 윤일을 거절한다")
    void rejectsFutureOrInvalidDate(String date) {
        assertThatThrownBy(() -> SignupCitizen.signupBirthDate(date, MIDNIGHT.minusSeconds(1)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_INVALID_REQUEST));
    }
}
