package com.moduta.rental.central.application.slot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;

class GetCurrentSlotTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";

    private final UserSlotRepository slots = mock();
    private final PlatformTransactionManager transactions = mock();
    private final GetCurrentSlot getCurrentSlot = new GetCurrentSlot(slots, transactions);

    @Test
    @DisplayName("F-RNT-10 E2 DB 연결을 얻지 못하면 '잠시 후 다시'(503)로 답한다")
    void answersUnavailableWithoutConnection() {
        when(transactions.getTransaction(any())).thenThrow(new CannotCreateTransactionException("연결 없음"));

        assertUnavailable();
    }

    @ParameterizedTest
    @ValueSource(classes = {DataAccessResourceFailureException.class, QueryTimeoutException.class})
    @DisplayName("F-RNT-10 E2 읽는 도중 DB 연결이 끊기거나 늦어도 '잠시 후 다시'(503)로 답한다")
    void answersUnavailableWhileReading(Class<? extends DataAccessException> failure) {
        when(slots.findOccupant(USER)).thenThrow(mock(failure));

        assertUnavailable();
    }

    @Test
    @DisplayName("API-RNT-23 DB 장애가 아닌 오류는 503으로 바꾸지 않는다")
    void keepsOtherErrors() {
        when(slots.findOccupant(USER)).thenThrow(new DataIntegrityViolationException("버그"));

        assertThatThrownBy(() -> getCurrentSlot.execute(USER)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private void assertUnavailable() {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> getCurrentSlot.execute(USER))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE));
    }
}
