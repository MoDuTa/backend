package com.moduta.billing.application.withdrawal;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 등록해 둔 앞 요청({@code addWithdrawalLock})의 접수 시각은 {@code START}다. */
@BillingTest
class LockWithdrawalTest {

    private static final OffsetDateTime LATER = START.plusMinutes(1);

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("F-BIL-13 기본 흐름 남은 거래가 없으면 잠그고 전국의 만료 전 이용권 수를 답한다")
    void locks() {
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U1", "002", "ISSUED", START.plusHours(1), START.minusDays(1));
        fixture.addPass("P3", "U1", "001", "ISSUED", START, START.minusDays(2));
        fixture.addPass("P4", "U1", "001", "REFUNDED", null, START.minusDays(1));
        fixture.addPass("P5", "U1", "001", "VOID", null, START.minusDays(1));
        fixture.addPass("P6", "U2", "001");

        LockWithdrawalResult result = lock("W1", START);

        assertLocked(result, 2);
        assertThat(fixture.row("SELECT * FROM withdrawal_lock"))
                .containsEntry("user_id", "U1")
                .containsEntry("withdrawal_request_id", "W1")
                .containsEntry("status", "PROCESSING")
                .containsEntry("remaining_pass_count", 2)
                .containsEntry("closed_at", null);
        assertThat(fixture.count("withdrawal_lock WHERE accepted_at = '2026-12-24T09:00:00+09:00'"))
                .isOne();
        assertThat(fixture.count("pass WHERE status = 'ISSUED'")).isEqualTo(4);
    }

    @Test
    @DisplayName("F-BIL-13 기본 흐름 billing에 기록이 없는 회원도 잠근다")
    void locksUnknownMember() {
        assertLocked(lock("W1", START), 0);
    }

    @Test
    @DisplayName("F-BIL-13 E1 미납이 있으면 다른 지자체 것까지 건수와 합계를 답하고 잠그지 않는다")
    void blocksByArrears() {
        fixture.addArrears("A1", "U1", "001", 500);
        fixture.addArrears("A2", "U1", "002", 1_000);
        fixture.addArrears("A3", "U2", "001", 2_000);

        LockWithdrawalResult result = lock("W1", START);

        assertBlocked(result, "ARREARS=2");
        assertThat(result.getUnpaidTotal()).isEqualTo(1_500);
    }

    @Test
    @DisplayName("F-BIL-13 E1 결제 대기 주문이 있으면 잠그지 않는다")
    void blocksByPendingOrder() {
        fixture.addPendingOrder("O1", "U1", "001", null, false);
        fixture.addPendingOrder("O2", "U1", "002", "PAY-2", true);
        fixture.addPendingOrder("O3", "U2", "001", null, false);

        LockWithdrawalResult result = lock("W1", START);

        assertBlocked(result, "ORDER_PENDING=2");
        assertThat(result.getUnpaidTotal()).isNull();
    }

    @Test
    @DisplayName("F-BIL-13 E1 미납 결제가 진행 중이면 미납과 함께 답하고 잠그지 않는다")
    void blocksByArrearsPayment() {
        fixture.addArrears("A1", "U1", "001", 500);
        fixture.addArrearsPayment("R1", "U1", "001", "PAY-1", false, "A1");

        LockWithdrawalResult result = lock("W1", START);

        assertBlocked(result, "ARREARS=1", "ARREARS_PAYMENT_CHECKING=1");
        assertThat(result.getUnpaidTotal()).isEqualTo(500);
    }

    @Test
    @DisplayName("F-BIL-13 E1 이용권 환불이 진행 중이면 잠그지 않고, 끝난 환불은 막지 않는다")
    void blocksByPassRefund() {
        fixture.addPass("P1", "U1", "001", "REFUNDING", null, START.minusDays(1));
        fixture.addPass("P2", "U1", "001");
        fixture.addPassRefund("F1", "P1", "CHECKING");
        fixture.addPassRefund("F2", "P2", "REJECTED");

        assertBlocked(lock("W1", START), "PASS_REFUND_CHECKING=1");

        fixture.jdbc()
                .sql("DELETE FROM pass_refund WHERE refund_attempt_id = 'F1'")
                .update();
        assertLocked(lock("W1", START), 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"REFUND_WAIT", "MANUAL"})
    @DisplayName("F-BIL-13 E1 차액 환불이 진행 중이거나 수동 확인이 필요하면 잠그지 않는다")
    void blocksByDiffRefund(String status) {
        fixture.addArrears("A1", "U1", "001", 500);
        fixture.addCorrection("A1", status);

        assertBlocked(lock("W1", START), "DIFF_REFUND_OPEN=1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FIXED", "REFUNDED"})
    @DisplayName("F-BIL-13 기본 흐름 돌려줄 차액이 없거나 다 돌려준 정정은 막지 않는다")
    void ignoresClosedCorrection(String status) {
        fixture.addArrears("A1", "U1", "001", 500);
        fixture.addCorrection("A1", status);

        assertLocked(lock("W1", START), 0);
    }

    @Test
    @DisplayName("F-BIL-13 E1 여러 사유가 함께 있으면 모두 명세의 순서로 답한다")
    void blocksByAllReasons() {
        fixture.addPass("P1", "U1", "001", "REFUNDING", null, START.minusDays(1));
        fixture.addPassRefund("F1", "P1", "CHECKING");
        fixture.addArrears("A1", "U1", "001", 700);
        fixture.addCorrection("A1", "MANUAL");
        fixture.addArrears("A2", "U1", "001", 500);
        fixture.addArrearsPayment("R1", "U1", "001", "PAY-1", false, "A2");
        fixture.addPendingOrder("O1", "U1", "001", null, false);

        LockWithdrawalResult result = lock("W1", START);

        assertBlocked(
                result,
                "ARREARS=1",
                "ORDER_PENDING=1",
                "ARREARS_PAYMENT_CHECKING=1",
                "PASS_REFUND_CHECKING=1",
                "DIFF_REFUND_OPEN=1");
        assertThat(result.getUnpaidTotal()).isEqualTo(500);
    }

    @Test
    @DisplayName("API-BIL-23 거절한 요청은 기록하지 않아, 미납을 낸 뒤 같은 번호로 다시 오면 잠근다")
    void judgesAgainAfterBlock() {
        fixture.addArrears("A1", "U1", "001", 500);
        assertBlocked(lock("W1", START), "ARREARS=1");

        fixture.addCorrection("A1", "FIXED");
        assertLocked(lock("W1", START), 0);
    }

    @Test
    @DisplayName("API-BIL-23 잠근 요청이 다시 오면 그사이 바뀐 거래와 이용권을 보지 않고 처음 답을 준다")
    void answersSameRequest() {
        fixture.addPass("P1", "U1", "001");
        // DB에 저장되지 않는 나노초가 있어도 같은 요청이다
        OffsetDateTime acceptedAt = START.plusNanos(123_456_789);
        lock("W1", acceptedAt);
        fixture.addPass("P2", "U1", "001");
        fixture.addArrears("A1", "U1", "001", 500);

        assertLocked(lock("W1", acceptedAt.withOffsetSameInstant(ZoneOffset.UTC)), 1);
        assertThat(fixture.count("withdrawal_lock")).isOne();
    }

    @Test
    @DisplayName("API-BIL-23 같은 요청 번호에 접수 시각이 다르면 거절하고 처음 기록을 둔다")
    void rejectsOtherAcceptedAt() {
        lock("W1", START);

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> lock("W1", LATER))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_KEY_CONFLICT));
        assertStatuses("W1=PROCESSING");
        assertThat(fixture.count("withdrawal_lock WHERE accepted_at = '2026-12-24T09:00:00+09:00'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELED", "CONFIRMED", "REPLACED"})
    @DisplayName("F-BIL-13 E2 이미 끝난 요청이 다시 오면 잠그지 않고 그 상태를 답한다")
    void answersClosedRequest(String status) {
        fixture.addWithdrawalLock("U1", "W1", status);

        assertNotLocked(lock("W1", START), status, null);
        assertStatuses("W1=" + status);
    }

    @Test
    @DisplayName("F-BIL-13 E2 취소가 잠금보다 먼저 온 요청은 접수 시각이 없어도 잠그지 않고, 다음 요청은 잠근다")
    void doesNotLockAfterEarlyCancel() {
        fixture.addWithdrawalLock("U1", "W1", "CANCELED");
        fixture.jdbc().sql("UPDATE withdrawal_lock SET accepted_at = NULL").update();

        assertNotLocked(lock("W1", START), "CANCELED", null);
        assertLocked(lock("W2", LATER), 0);
        assertStatuses("W1=CANCELED", "W2=PROCESSING");
    }

    @Test
    @DisplayName("F-BIL-13 E2 더 늦게 접수한 새 요청이 오면 앞 잠금을 끝내고 새 요청으로 잠근다")
    void replacesEarlierLock() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        assertLocked(lock("W2", LATER), 0);

        assertStatuses("W1=REPLACED", "W2=PROCESSING");
        assertThat(fixture.count("withdrawal_lock WHERE withdrawal_request_id = 'W1' AND closed_at IS NOT NULL"))
                .isOne();
        assertNotLocked(lock("W1", START), "REPLACED", "W2");
    }

    @Test
    @DisplayName("D-BIL-63 더 늦게 접수한 새 요청은 거절하더라도 앞 잠금을 끝내 구매와 대여를 막지 않는다")
    void endsEarlierLockWhenBlocked() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        fixture.addArrears("A1", "U1", "001", 500);

        LockWithdrawalResult result = lock("W2", LATER);

        assertThat(result.getResult()).isEqualTo("BLOCKED");
        assertThat(result.getLockStatus()).isNull();
        assertStatuses("W1=REPLACED");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("F-BIL-13 E2 접수 시각이 같거나 이른 다른 요청이 오면 앞 잠금을 두고 그 번호를 답한다")
    void keepsLaterLock(int minutes) {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        fixture.addArrears("A1", "U1", "001", 500);

        assertNotLocked(lock("W2", START.plusMinutes(minutes)), null, "W1");
        assertStatuses("W1=PROCESSING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELED", "REPLACED"})
    @DisplayName("D-BIL-63 더 늦게 접수한 요청이 이미 끝났으면 뒤늦게 도착한 앞 요청은 잠그지 않는다")
    void doesNotLockLateArrival(String status) {
        fixture.addWithdrawalLock("U1", "W2", status);

        assertNotLocked(lock("W1", START.minusMinutes(1)), null, null);
        assertStatuses("W2=" + status);
    }

    @Test
    @DisplayName("D-BIL-63 탈퇴가 확정된 회원은 더 늦게 접수한 요청이 와도 잠그지 않는다")
    void doesNotLockWithdrawnMember() {
        fixture.addWithdrawalLock("U1", "W1", "CONFIRMED");

        assertNotLocked(lock("W2", LATER), null, null);
        assertStatuses("W1=CONFIRMED");
    }

    private LockWithdrawalResult lock(String requestId, OffsetDateTime acceptedAt) {
        return lockWithdrawal.execute(command(requestId, acceptedAt));
    }

    static LockWithdrawalCommand command(String requestId, OffsetDateTime acceptedAt) {
        return LockWithdrawalCommand.builder()
                .userId("U1")
                .withdrawalRequestId(requestId)
                .acceptedAt(acceptedAt)
                .build();
    }

    private static void assertLocked(LockWithdrawalResult result, int remainingPassCount) {
        assertThat(result.getResult()).isEqualTo("LOCKED");
        assertThat(result.getLockStatus()).isEqualTo("PROCESSING");
        assertThat(result.getRemainingPassCount()).isEqualTo(remainingPassCount);
        assertThat(result.getBlocks()).isEmpty();
        assertThat(result.getUnpaidTotal()).isNull();
        assertThat(result.getActiveWithdrawalRequestId()).isNull();
    }

    private void assertBlocked(LockWithdrawalResult result, String... blocks) {
        assertThat(result.getResult()).isEqualTo("BLOCKED");
        assertThat(result.getLockStatus()).isNull();
        assertThat(result.getRemainingPassCount()).isNull();
        assertThat(result.getBlocks())
                .extracting(block -> block.getReason() + "=" + block.getCount())
                .containsExactly(blocks);
        assertThat(result.getActiveWithdrawalRequestId()).isNull();
        assertThat(fixture.count("withdrawal_lock")).isZero();
    }

    private static void assertNotLocked(LockWithdrawalResult result, String lockStatus, String activeRequestId) {
        assertThat(result.getResult()).isEqualTo("NOT_LOCKED");
        assertThat(result.getLockStatus()).isEqualTo(lockStatus);
        assertThat(result.getRemainingPassCount()).isNull();
        assertThat(result.getBlocks()).isEmpty();
        assertThat(result.getUnpaidTotal()).isNull();
        assertThat(result.getActiveWithdrawalRequestId()).isEqualTo(activeRequestId);
    }

    private void assertStatuses(String... expected) {
        List<String> statuses = fixture.texts("""
                SELECT withdrawal_request_id || '=' || status FROM withdrawal_lock ORDER BY withdrawal_request_id
                """);
        assertThat(statuses).containsExactly(expected);
    }
}
