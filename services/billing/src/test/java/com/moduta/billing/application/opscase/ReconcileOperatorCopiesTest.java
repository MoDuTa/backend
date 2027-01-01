package com.moduta.billing.application.opscase;

import static com.moduta.billing.application.opscase.ApplyOperatorStateTest.CASES;
import static com.moduta.billing.application.opscase.ApplyOperatorStateTest.OPERATORS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.port.AccountPort;
import com.moduta.billing.application.port.AccountPort.OperatorPage;
import com.moduta.billing.domain.opscase.ListedOperator;
import com.moduta.billing.domain.opscase.OperatorState;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.event.testing.OutboxEvents;
import java.io.IOException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 담당 계정 OP1의 버전 3에 C1이, OP2의 버전 1에 C2가 배정돼 있다. */
@BillingTest
class ReconcileOperatorCopiesTest {

    @Autowired
    ReconcileOperatorCopies reconcileOperatorCopies;

    @Autowired
    ApplyOperatorState applyOperatorState;

    @Autowired
    AccountPort accountPort;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addCases() {
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.addOperator("OP2", "ACTIVE", 1);
        fixture.addCase("C1", "LATE_SUCCESS", "ORDER", "O1");
        fixture.addCase("C2", "LATE_SUCCESS", "ORDER", "O2");
        fixture.assignCase("C1", "OP1", 3);
        fixture.assignCase("C2", "OP2", 1);
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 놓친 발급과 중지를 채우고 중지된 계정의 배정을 한 번만 푼다")
    void fillsMissed() {
        when(accountPort.listBillingOperators(null))
                .thenReturn(page("OP2", listed("OP1", "STOPPED", 4), listed("OP2", "ACTIVE", 1)));
        when(accountPort.listBillingOperators("OP2")).thenReturn(page(null, listed("OP3", "ACTIVE", 1)));

        reconcileOperatorCopies.execute();
        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 STOPPED 4", "OP2 ACTIVE 1", "OP3 ACTIVE 1");
        assertThat(fixture.texts(CASES)).containsExactly("C1 - 2", "C2 OP2 1");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 버전이 같고 상태가 다르면 원본에 맞추고 차단을 푼다")
    void correctsSameVersion() {
        jdbc.sql("UPDATE billing_operator SET is_blocked = true").update();
        when(accountPort.listBillingOperators(null))
                .thenReturn(page(null, listed("OP1", "STOPPED", 3), listed("OP2", "ACTIVE", 1)));

        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 STOPPED 3", "OP2 ACTIVE 1");
        assertThat(fixture.texts(CASES)).containsExactly("C1 - 2", "C2 OP2 1");
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 끝까지 받은 목록에 없는 계정은 중지로 바꾸고 배정을 푼다")
    void stopsMissing() {
        when(accountPort.listBillingOperators(null)).thenReturn(page(null, listed("OP2", "ACTIVE", 1)));

        reconcileOperatorCopies.execute();
        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 STOPPED 3", "OP2 ACTIVE 1");
        assertThat(fixture.texts(CASES)).containsExactly("C1 - 2", "C2 OP2 1");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 중지로 맞춘 계정을 같은 버전의 사용으로 되돌려도 풀린 배정은 되살리지 않는다")
    void keepsReleasedAfterCorrection() {
        when(accountPort.listBillingOperators(null))
                .thenReturn(page(null, listed("OP2", "ACTIVE", 1)))
                .thenReturn(page(null, listed("OP1", "ACTIVE", 3), listed("OP2", "ACTIVE", 1)));

        reconcileOperatorCopies.execute();
        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 ACTIVE 3", "OP2 ACTIVE 1");
        assertThat(fixture.texts(CASES)).containsExactly("C1 - 2", "C2 OP2 1");
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 둘째 쪽을 받지 못하면 받은 계정만 맞추고 나머지를 없어진 계정으로 보지 않는다")
    void keepsWhenPageFails() {
        when(accountPort.listBillingOperators(null)).thenReturn(page("OP1", listed("OP1", "STOPPED", 4)));
        when(accountPort.listBillingOperators("OP1"))
                .thenThrow(RemoteCallException.noResponse("account", new IOException()));

        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 STOPPED 4", "OP2 ACTIVE 1");
        assertThat(fixture.texts(CASES)).containsExactly("C1 - 2", "C2 OP2 1");
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 상태를 읽을 수 없거나 저장하지 못한 계정은 지금 사본을 두고 나머지를 맞춘다")
    void continuesAfterBroken() {
        when(accountPort.listBillingOperators(null))
                .thenReturn(page(
                        null,
                        new ListedOperator("OP1", null),
                        listed("X".repeat(41), "ACTIVE", 1),
                        listed("OP2", "STOPPED", 2)));

        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 ACTIVE 3", "OP2 STOPPED 2");
        assertThat(fixture.texts(CASES)).containsExactly("C1 OP1 1", "C2 - 2");
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 목록을 받는 사이에 온 발급·중지 통지를 옛 목록으로 되돌리지 않는다")
    void keepsNewerNotice() {
        when(accountPort.listBillingOperators(null)).thenAnswer(call -> {
            applyOperatorState.execute(OperatorState.of("OP1", "STOPPED", 4L));
            applyOperatorState.execute(OperatorState.of("OP3", "ACTIVE", 1L));
            return page(null, listed("OP1", "ACTIVE", 3), listed("OP2", "ACTIVE", 1));
        });

        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 STOPPED 4", "OP2 ACTIVE 1", "OP3 ACTIVE 1");
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 목록에 없던 계정이라도 그사이 새 버전의 통지가 왔으면 중지로 바꾸지 않는다")
    void keepsResumed() {
        when(accountPort.listBillingOperators(null)).thenAnswer(call -> {
            applyOperatorState.execute(OperatorState.of("OP1", "ACTIVE", 5L));
            return page(null, listed("OP2", "ACTIVE", 1));
        });

        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 ACTIVE 5", "OP2 ACTIVE 1");
    }

    @Test
    @DisplayName("F-BIL-21 하루 한 번 대조: 다른 pod의 대조가 없어진 계정을 중지한 뒤 옛 목록이 와도 되살리지 않는다")
    void keepsStoppedByOtherPod() {
        when(accountPort.listBillingOperators(null))
                .thenAnswer(call -> {
                    reconcileOperatorCopies.execute();
                    return page(null, listed("OP1", "ACTIVE", 3), listed("OP2", "ACTIVE", 1));
                })
                .thenReturn(page(null, listed("OP2", "ACTIVE", 1)));

        reconcileOperatorCopies.execute();

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 STOPPED 3", "OP2 ACTIVE 1");
        assertThat(fixture.texts(CASES)).containsExactly("C1 - 2", "C2 OP2 1");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    private static OperatorPage page(@Nullable String nextCursor, ListedOperator... operators) {
        return new OperatorPage(List.of(operators), nextCursor);
    }

    private static ListedOperator listed(String accountId, String status, long stateVersion) {
        return new ListedOperator(accountId, OperatorState.of(accountId, status, stateVersion));
    }
}
