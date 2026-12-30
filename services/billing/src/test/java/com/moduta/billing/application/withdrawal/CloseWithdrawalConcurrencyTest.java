package com.moduta.billing.application.withdrawal;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.withdrawal.LockWithdrawalTest.command;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 탈퇴 취소와 확정이 잠금이나 같은 이벤트와 두 pod에서 겹칠 때. */
@BillingTest
class CloseWithdrawalConcurrencyTest {

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    CancelWithdrawal cancelWithdrawal;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @RepeatedTest(10)
    @DisplayName("F-BIL-20 1단계 같은 요청의 잠금과 취소가 함께 와도 취소로 끝난다")
    void cancelsWhileLocking() {
        together(() -> lockWithdrawal.execute(command("W1", START)), () -> cancel("W1"));

        assertThat(statuses()).containsExactly("W1=CANCELED");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-20 E1 앞 요청의 확정과 새 요청의 잠금이 함께 오면 먼저 반영한 쪽만 남는다")
    void confirmsWhileReplacing() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        together(() -> confirm("W1"), () -> lockWithdrawal.execute(command("W2", START.plusMinutes(1))));

        boolean isConfirmed = statuses().contains("W1=CONFIRMED");
        if (isConfirmed) {
            assertThat(statuses()).containsExactly("W1=CONFIRMED");
        } else {
            assertThat(statuses()).containsExactly("W1=REPLACED", "W2=PROCESSING");
        }
        assertThat(fixture.texts("SELECT status FROM pass")).containsExactly(isConfirmed ? "VOID" : "ISSUED");
        assertThat(fixture.count("ops_case")).isEqualTo(isConfirmed ? 0 : 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-20 E1 맞지 않는 같은 확정이 함께 와도 확인 건과 경보는 하나씩만 생긴다")
    void reportsConflictOnce() {
        together(() -> confirm("W1"), () -> confirm("W1"));

        assertThat(fixture.count("ops_case")).isOne();
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-20 E1 같은 확정이 함께 와도 한 번만 반영하고 충돌로 보지 않는다")
    void confirmsOnce() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        together(() -> confirm("W1"), () -> confirm("W1"));

        assertThat(statuses()).containsExactly("W1=CONFIRMED");
        assertThat(fixture.texts("SELECT status FROM pass")).containsExactly("VOID");
        assertThat(fixture.count("ops_case")).isZero();
    }

    private String cancel(String requestId) {
        cancelWithdrawal.execute("U1", requestId);
        return requestId;
    }

    private String confirm(String requestId) {
        confirmWithdrawal.execute(ConfirmWithdrawalTest.command(requestId));
        return requestId;
    }

    private static void together(Callable<Object> first, Callable<Object> second) {
        List<Outcome<Object>> outcomes = ConcurrentCalls.together(first, second);
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
    }

    private List<String> statuses() {
        return fixture.texts("""
                SELECT withdrawal_request_id || '=' || status FROM withdrawal_lock ORDER BY withdrawal_request_id
                """);
    }
}
