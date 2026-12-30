package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.MarkPassUsageCommand;
import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class MarkPassUsageTest {

    @Autowired
    MarkPassUsage markPassUsage;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("F-BIL-11 1번 쓰임 자격이 있으면 대여 요청 번호로 사용을 표시하고 이용권 조건을 답한다")
    void marks() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(1));

        PassUsageResult result = markPassUsage.execute(command("RQ1", "U1", "001", "P1"));

        assertThat(result.getStatus()).isEqualTo("MARKED");
        assertThat(result.getPassId()).isEqualTo("P1");
        assertThat(result.getRideMinutes()).isEqualTo(60);
        assertThat(result.getExpiresAt()).isEqualTo(START.plusHours(1));
        assertThat(result.getMarkedAt()).isEqualTo(START);
        assertThat(fixture.row("SELECT * FROM pass_usage"))
                .containsEntry("rent_request_id", "RQ1")
                .containsEntry("pass_id", "P1")
                .containsEntry("user_id", "U1")
                .containsEntry("tenant_id", "001")
                .containsEntry("status", "MARKED")
                .containsEntry("rental_id", null);
    }

    @Test
    @DisplayName("F-BIL-11 2번 쓰임 같은 요청이 다시 오면 그사이 만료되거나 미납이 생겼어도 처음 승인 결과를 답한다")
    void answersFirstAgain() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(1));
        markPassUsage.execute(command("RQ1", "U1", "001", "P1"));
        fixture.addArrears("A1", "U1", "001", 500);
        clock.advance(Duration.ofHours(2));

        PassUsageResult again = markPassUsage.execute(command("RQ1", "U1", "001", "P1"));

        assertThat(again.getStatus()).isEqualTo("MARKED");
        assertThat(again.getMarkedAt()).isEqualTo(START);
        assertThat(fixture.count("pass_usage")).isOne();
    }

    @ParameterizedTest
    @CsvSource({"USED, R-RQ1", "INVALID,"})
    @DisplayName("F-BIL-11 2번 쓰임 확정·무효로 끝난 요청은 그 상태를 답한다")
    void answersClosedStatus(String status, String rentalId) {
        fixture.addPass("P1", "U1", "001");
        fixture.addUsage("RQ1", "P1", "U1", "001", status);

        PassUsageResult result = markPassUsage.execute(command("RQ1", "U1", "001", "P1"));

        assertThat(result.getStatus()).isEqualTo(status);
        assertThat(result.getRentalId()).isEqualTo(rentalId);
    }

    @Test
    @DisplayName("F-BIL-11 E1·E2 해제가 먼저 온 요청은 자격이 있어도 거절한다")
    void rejectsReleased() {
        fixture.addPass("P1", "U1", "001");
        fixture.addUsage("RQ1", "P1", "U1", "001", "RELEASED");

        assertRejected(command("RQ1", "U1", "001", "P1"), BillingErrorCode.BIL_USAGE_RELEASED);
        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "RELEASED");
    }

    @ParameterizedTest
    @CsvSource({"U2, 001, P2", "U1, 002, P3", "U1, 001, P4"})
    @DisplayName("API-BIL-21 같은 대여 요청 번호에 회원·지자체·이용권이 다르면 거절하고 처음 기록을 두고 간다")
    void rejectsOtherContent(String userId, String tenantId, String passId) {
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U2", "001");
        fixture.addPass("P3", "U1", "002");
        fixture.addPass("P4", "U1", "001");
        markPassUsage.execute(command("RQ1", "U1", "001", "P1"));

        assertRejected(command("RQ1", userId, tenantId, passId), BillingErrorCode.BIL_KEY_CONFLICT);
        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("pass_id", "P1");
    }

    @Test
    @DisplayName("F-BIL-11 E1 전국 미납, 탈퇴 처리 중 순서로 거절한다(D-BIL-59)")
    void rejectsRestrictedMember() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        assertRejected(command("RQ1", "U1", "001", "P1"), BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS);

        fixture.addArrears("A1", "U1", "002", 500);
        assertRejected(command("RQ1", "U1", "001", "P1"), BillingErrorCode.BIL_ARREARS_RESTRICTED);
        assertThat(fixture.count("pass_usage")).isZero();
    }

    @Test
    @DisplayName("F-BIL-11 E1·R-BIL-05 탈퇴가 확정된 회원의 사용 표시는 거절하고 기록하지 않는다")
    void rejectsWithdrawnMember() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", "CONFIRMED");

        assertRejected(command("RQ1", "U1", "001", "P1"), BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS);
        assertThat(fixture.count("pass_usage")).isZero();
    }

    @Test
    @DisplayName("F-BIL-11 E1 이용권이 없거나, 남의 것이거나, 다른 지자체 것이거나, 환불·소멸됐으면 쓸 수 없음")
    void rejectsUnusablePass() {
        fixture.addPass("P2", "U2", "001");
        fixture.addPass("P3", "U1", "002");
        fixture.addPass("P4", "U1", "001", "REFUNDED", null, START.minusDays(1));
        fixture.addPass("P5", "U1", "001", "VOID", null, START.minusDays(1));

        for (String passId : new String[] {"P1", "P2", "P3", "P4", "P5"}) {
            assertRejected(command("RQ1", "U1", "001", passId), BillingErrorCode.BIL_PASS_NOT_USABLE);
        }
        assertThat(fixture.count("pass_usage")).isZero();
    }

    @Test
    @DisplayName("F-BIL-11 E1 만료 직전에는 표시하고 만료 시각이 되면 거절한다")
    void rejectsExpiredPass() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(1));
        clock.advance(Duration.ofHours(1).minusSeconds(1));
        markPassUsage.execute(command("RQ1", "U1", "001", "P1"));

        clock.advance(Duration.ofSeconds(1));
        assertRejected(command("RQ2", "U1", "001", "P1"), BillingErrorCode.BIL_PASS_EXPIRED);
        assertThat(fixture.texts("SELECT rent_request_id FROM pass_usage")).containsExactly("RQ1");
    }

    @Test
    @DisplayName("F-BIL-11 E1 환불 중이면 거절하고 기록하지 않아, 환불이 실패한 뒤 같은 번호로 다시 오면 표시한다")
    void judgesAgainAfterReject() {
        fixture.addPass("P1", "U1", "001", "REFUNDING", null, START.minusDays(1));
        assertRejected(command("RQ1", "U1", "001", "P1"), BillingErrorCode.BIL_PASS_REFUNDING);
        assertThat(fixture.count("pass_usage")).isZero();

        fixture.jdbc().sql("UPDATE pass SET status = 'ISSUED'").update();
        assertThat(markPassUsage.execute(command("RQ1", "U1", "001", "P1")).getStatus())
                .isEqualTo("MARKED");
    }

    static MarkPassUsageCommand command(String rentRequestId, String userId, String tenantId, String passId) {
        return MarkPassUsageCommand.builder()
                .rentRequestId(rentRequestId)
                .userId(userId)
                .tenantId(tenantId)
                .passId(passId)
                .build();
    }

    private void assertRejected(MarkPassUsageCommand command, BillingErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> markPassUsage.execute(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
