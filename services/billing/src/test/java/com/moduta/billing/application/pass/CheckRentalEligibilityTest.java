package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.RentalEligibilityResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BillingTest
class CheckRentalEligibilityTest {

    @Autowired
    CheckRentalEligibility checkRentalEligibility;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-10 1번 쓰임 사용 전 이용권의 번호와 1회 이용 시간을 만료 시각 없이 답한다")
    void allowsUnusedPass() {
        fixture.addPass("P1", "U1", "001");

        RentalEligibilityResult result = checkRentalEligibility.execute("U1", "001");

        assertThat(result.isEligible()).isTrue();
        assertThat(result.getRejectReason()).isNull();
        assertThat(result.getUnpaidTotal()).isNull();
        assertThat(result.getPassId()).isEqualTo("P1");
        assertThat(result.getRideMinutes()).isEqualTo(60);
        assertThat(result.getDisplayStatus()).isEqualTo("UNUSED");
        assertThat(result.getExpiresAt()).isNull();
    }

    @Test
    @DisplayName("F-BIL-10 1번 쓰임 유효한 이용권은 만료 시각과 함께 답하고, 앞서 만료된 이용권은 고르지 않는다")
    void allowsValidPass() {
        fixture.addPass("OLD", "U1", "001", "ISSUED", START.minusDays(10), START.minusDays(11));
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(1));
        fixture.addPass("OTHER", "U1", "002");

        RentalEligibilityResult result = checkRentalEligibility.execute("U1", "001");

        assertThat(result.getPassId()).isEqualTo("P1");
        assertThat(result.getDisplayStatus()).isEqualTo("VALID");
        assertThat(result.getExpiresAt()).isEqualTo(START.plusHours(1));
    }

    @Test
    @DisplayName("F-BIL-10·D-BIL-59 유효한 이용권이 여러 장이면 쓰기 시작한 것을 만료가 이른 순서로, 그다음 사용 전을 먼저 발급한 순서로 쓴다")
    void picksStartedFirst() {
        fixture.addPass("UNUSED-NEW", "U1", "001", "ISSUED", null, START.minusHours(1));
        fixture.addPass("UNUSED-OLD", "U1", "001", "ISSUED", null, START.minusDays(3));
        fixture.addPass("LATE", "U1", "001", "ISSUED", START.plusHours(2), START.minusDays(5));
        fixture.addPass("EARLY", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(2));

        List<String> order = new ArrayList<>();
        for (int count = 0; count < 4; count++) {
            String passId = Objects.requireNonNull(
                    checkRentalEligibility.execute("U1", "001").getPassId());
            order.add(passId);
            jdbc.sql("UPDATE pass SET status = 'VOID', ended_at = issued_at WHERE pass_id = ?")
                    .param(passId)
                    .update();
        }

        assertThat(order).containsExactly("EARLY", "LATE", "UNUSED-OLD", "UNUSED-NEW");
    }

    @Test
    @DisplayName("F-BIL-10 E1 이용권이 없거나 다른 지자체·회원의 것이거나 환불·소멸됐으면 이용권 없음")
    void rejectsWithoutPass() {
        fixture.addPass("P1", "U1", "002");
        fixture.addPass("P2", "U2", "001");
        fixture.addPass("P3", "U1", "001", "REFUNDED", null, START.minusDays(2));
        fixture.addPass("P4", "U1", "001", "VOID", null, START.minusDays(1));

        assertRejected("PASS_NOT_FOUND");
    }

    @Test
    @DisplayName("F-BIL-10 E1 만료 시각이 되면 이용권 만료")
    void rejectsExpiredPass() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START, START.minusDays(1));

        assertRejected("PASS_EXPIRED");
    }

    @Test
    @DisplayName("F-BIL-10 E1 환불 중이면 환불 중. 만료된 이용권이 더 나중에 발급됐어도 환불 중을 먼저 답한다(D-BIL-59)")
    void rejectsRefundingPass() {
        fixture.addPass("P1", "U1", "001", "REFUNDING", null, START.minusDays(5));
        fixture.addPass("P2", "U1", "001", "ISSUED", START.minusDays(1), START.minusDays(2));

        assertRejected("PASS_REFUNDING");
    }

    @Test
    @DisplayName("F-BIL-10 E1 미납이면 다른 지자체 것까지 더한 전국 합계를 함께 답한다. 탈퇴와 이용권 사유보다 먼저다(D-BIL-59)")
    void rejectsArrearsFirst() {
        fixture.addArrears("A1", "U1", "001", 1_500);
        fixture.addArrears("A2", "U1", "002", 2_000_000_000);
        fixture.addArrears("A3", "U1", "003", 2_000_000_000);
        fixture.addArrears("A4", "U2", "001", 700);
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        RentalEligibilityResult result = assertRejected("ARREARS");

        assertThat(result.getUnpaidTotal()).isEqualTo(4_000_001_500L);
    }

    @Test
    @DisplayName("F-BIL-10 E1 탈퇴 처리 중이면 이용권보다 먼저 알린다. 취소된 탈퇴는 막지 않는다(D-BIL-59)")
    void rejectsWithdrawing() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        assertThat(assertRejected("WITHDRAWAL_IN_PROGRESS").getUnpaidTotal()).isNull();

        fixture.addPass("P2", "U2", "001");
        fixture.addWithdrawalLock("U2", "W2", "CANCELED");
        assertThat(checkRentalEligibility.execute("U2", "001").isEligible()).isTrue();
    }

    @Test
    @DisplayName("F-BIL-10 E1·R-BIL-05 탈퇴가 확정된 회원도 탈퇴 처리 중과 같은 사유로 막는다")
    void rejectsWithdrawn() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", "CONFIRMED");

        assertRejected("WITHDRAWAL_IN_PROGRESS");
    }

    private RentalEligibilityResult assertRejected(String reason) {
        RentalEligibilityResult result = checkRentalEligibility.execute("U1", "001");
        assertThat(result.isEligible()).isFalse();
        assertThat(result.getRejectReason()).isEqualTo(reason);
        assertThat(result.getPassId()).isNull();
        assertThat(result.getRideMinutes()).isNull();
        assertThat(result.getDisplayStatus()).isNull();
        assertThat(result.getExpiresAt()).isNull();
        return result;
    }
}
