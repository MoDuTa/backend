package com.moduta.account;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;
import static org.assertj.core.api.Assertions.*;

import com.moduta.account.domain.AccountInputs;
import com.moduta.common.core.error.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** F-ACC-01 시민 전화번호 회원가입 */
class SignupBirthDateTest {
    @ParameterizedTest
    @ValueSource(strings = {"2000-02-29", "2024-02-29", "1900-02-28", "2001-12-31"})
    @DisplayName("F-ACC-01 실제 날짜는 윤년 규칙에 따라 그대로 사용한다")
    void calendarDate(String value) {
        assertThat(AccountInputs.birthDate(value)).isEqualTo(value);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                " ",
                "0000-01-01",
                "1900-02-29",
                "2001-02-29",
                "2001-13-01",
                "2001-04-31",
                "2001-2-03",
                "2001-02-3",
                " 2001-02-03",
                "2001-02-03 ",
                "2001-02-03T00:00:00",
                "+10000-01-01"
            })
    @DisplayName("F-ACC-01 생년월일 누락·형식 오류·존재하지 않는 날짜는 입력 오류로 거절한다")
    void invalidDate(String value) {
        assertThatThrownBy(() -> AccountInputs.birthDate(value))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_INVALID_REQUEST));
    }
}
