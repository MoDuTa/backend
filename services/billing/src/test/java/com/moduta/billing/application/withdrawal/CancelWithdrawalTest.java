package com.moduta.billing.application.withdrawal;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.withdrawal.LockWithdrawalTest.command;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.common.core.testing.MovableClock;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class CancelWithdrawalTest {

    @Autowired
    CancelWithdrawal cancelWithdrawal;

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    WithdrawalLockRepository locks;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("F-BIL-20 1단계 취소되면 같은 요청의 잠금만 풀고 이용권은 그대로 둔다")
    void cancels() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        fixture.addWithdrawalLock("U2", "W2", "PROCESSING");
        clock.advance(Duration.ofMinutes(1));

        cancelWithdrawal.execute("U1", "W1");

        assertThat(lock("W1"))
                .containsEntry("status", "CANCELED")
                .containsEntry("closed_at", Timestamp.from(START.plusMinutes(1).toInstant()));
        assertThat(locks.isWithdrawingOrWithdrawn("U1")).isFalse();
        assertThat(locks.isWithdrawingOrWithdrawn("U2")).isTrue();
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", "ISSUED")
                .containsEntry("ended_at", null);
    }

    @Test
    @DisplayName("F-BIL-20 1단계 취소가 잠금보다 먼저 오면 기록해, 뒤늦은 같은 요청은 잠그지 않고 다음 요청은 잠근다")
    void recordsEarlyCancel() {
        cancelWithdrawal.execute("U1", "W1");

        assertThat(lock("W1")).containsEntry("status", "CANCELED").containsEntry("accepted_at", null);

        LockWithdrawalResult late = lockWithdrawal.execute(command("W1", START));
        assertThat(late.getResult()).isEqualTo("NOT_LOCKED");
        assertThat(late.getLockStatus()).isEqualTo("CANCELED");
        assertThat(lockWithdrawal.execute(command("W2", START.plusMinutes(1))).getResult())
                .isEqualTo("LOCKED");
    }

    @Test
    @DisplayName("F-BIL-20 E1 앞 요청의 취소가 뒤늦게 와도 지금 잠금을 유지한다")
    void keepsCurrentLock() {
        fixture.addWithdrawalLock("U1", "W1", "REPLACED");
        fixture.addWithdrawalLock("U1", "W3", "PROCESSING");

        cancelWithdrawal.execute("U1", "W1");
        cancelWithdrawal.execute("U1", "W2");

        assertThat(lock("W1")).containsEntry("status", "REPLACED");
        assertThat(lock("W2")).containsEntry("status", "CANCELED");
        assertThat(lock("W3")).containsEntry("status", "PROCESSING").containsEntry("closed_at", null);
        assertThat(locks.isWithdrawingOrWithdrawn("U1")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELED", "CONFIRMED", "REPLACED"})
    @DisplayName("F-BIL-20 E1 이미 끝난 요청의 취소가 다시 와도 처음 결과를 바꾸지 않는다")
    void keepsClosedResult(String status) {
        fixture.addWithdrawalLock("U1", "W1", status);
        Map<String, Object> before = lock("W1");
        clock.advance(Duration.ofMinutes(1));

        cancelWithdrawal.execute("U1", "W1");

        assertThat(lock("W1")).isEqualTo(before);
        assertThat(fixture.count("withdrawal_lock")).isOne();
    }

    private Map<String, Object> lock(String requestId) {
        return fixture.row("SELECT * FROM withdrawal_lock WHERE withdrawal_request_id = '" + requestId + "'");
    }
}
