package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.pass.PassRefundResults.completed;
import static com.moduta.billing.application.pass.PassRefundResults.failedByEvent;
import static com.moduta.billing.application.pass.PassRefundResults.rejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.pass.dto.RefundPassCommand;
import com.moduta.billing.application.pass.dto.RefundPassResult;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@BillingTest
class RefundPassTest {

    @Autowired
    RefundPass refundPass;

    @Autowired
    ApplyPassRefundResult applyPassRefundResult;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-04 3·4단계 이용권을 환불 중으로 바꾸고 시도를 커밋한 뒤 payment에 요청하고, 처리 중이면 확인 중으로 안내한다")
    void savesBeforeRequest() {
        fixture.addPaidPass("P1", "U1", "001", null);
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "REFUNDING");
            assertThat(fixture.row("SELECT * FROM pass_refund"))
                    .containsEntry("refund_attempt_id", call.getArgument(0))
                    .containsEntry("status", "CHECKING")
                    .containsEntry("is_processing_guided", false);
            return Optional.empty();
        });

        RefundPassResult result = refundPass.execute(command("K1", "P1"));

        verify(payments).requestRefund(result.getRefundAttemptId(), "PAY-P1", "ITEM-P1", 30_000);
        assertThat(result)
                .usingRecursiveComparison()
                .ignoringFields("refundAttemptId", "requestedAt")
                .isEqualTo(RefundPassResult.builder()
                        .isCreated(true)
                        .passId("P1")
                        .status("CHECKING")
                        .amount(30_000)
                        .refundRule("FULL")
                        .build());
        assertThat(result.getRequestedAt()).isEqualTo(START);
        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("user_id", "U1")
                .containsEntry("tenant_id", "001")
                .containsEntry("request_key", "K1")
                .containsEntry("is_processing_guided", true)
                .containsEntry("requested_at", at(START))
                .containsEntry("check_count", 0)
                .containsEntry("next_check_at", at(START.plusMinutes(1)));
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"240, 10000", "239, 9000", "24, 1000"})
    @DisplayName("F-BIL-04 2단계·R-BIL-04 쓰기 시작한 이용권은 신청을 받은 시각의 남은 일수만큼 요청한다")
    void refundsRemainingDays(int remainingHours, int amount) {
        fixture.addPaidPass("P1", "U1", "001", START.plusHours(remainingHours));
        answer((id, requested) -> null);

        RefundPassResult result = refundPass.execute(command("K1", "P1"));

        assertThat(result.getRefundRule()).isEqualTo("PRORATED");
        assertThat(result.getAmount()).isEqualTo(amount);
        verify(payments).requestRefund(any(), any(), any(), eq(amount));
    }

    @Test
    @DisplayName("F-BIL-04 3단계·D-BIL-45 바로 완료된 응답은 이벤트를 기다리지 않고 반영해 완료로 답하고 알림함에 알린다")
    void completesAtOnce() {
        fixture.addPaidPass("P1", "U1", "001", null);
        answer((id, amount) -> completed(id, "P1", amount));

        RefundPassResult result = refundPass.execute(command("K1", "P1"));

        assertThat(result.getStatus()).isEqualTo("COMPLETED");
        assertThat(result.getCardCancelAmount()).isEqualTo(27_000);
        assertThat(result.getMileageRestoreAmount()).isEqualTo(3_000);
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "REFUNDED");
        assertThat(alertTypes()).containsExactly("BIL_PASS_REFUND_COMPLETED");
    }

    @Test
    @DisplayName("F-BIL-04 E2 payment가 받지 않으면 발급 상태로 돌리고 거절로 답하며, 따로 알리지 않고 새 신청을 받는다")
    void rejectsAtOnce() {
        fixture.addPaidPass("P1", "U1", "001", null);
        answer((id, amount) -> rejected(id, "P1"));

        RefundPassResult result = refundPass.execute(command("K1", "P1"));

        assertThat(result.isCreated()).isTrue();
        assertThat(result.getStatus()).isEqualTo("REJECTED");
        assertThat(result.getFailReason()).isEqualTo("PAY_REFUND_EXCEEDS_BALANCE");
        assertThat(result.getCardCancelAmount()).isNull();
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "ISSUED");
        assertThat(fixture.count("outbox_event")).isZero();

        answer((id, amount) -> null);
        RefundPassResult next = refundPass.execute(command("K2", "P1"));

        assertThat(next.getStatus()).isEqualTo("CHECKING");
        assertThat(next.getRefundAttemptId()).isNotEqualTo(result.getRefundAttemptId());
    }

    @Test
    @DisplayName("F-BIL-04 A1·D-BIL-67 같은 요청이 다시 오면 payment를 다시 부르지 않고 처음 시도의 지금 상태를 답한다")
    void answersSameRequest() {
        fixture.addPaidPass("P1", "U1", "001", null);
        answer((id, amount) -> null);
        String refundAttemptId = refundPass.execute(command("K1", "P1")).getRefundAttemptId();

        RefundPassResult checking = refundPass.execute(command("K1", "P1"));
        applyPassRefundResult.execute(completed(refundAttemptId, "P1", 30_000));
        // 신청 기한이 지나 새로는 받을 수 없는 때에 와도 처음 시도의 결과를 답한다
        clock.advance(Duration.ofDays(30));
        RefundPassResult closed = refundPass.execute(command("K1", "P1"));

        assertThat(List.of(checking, closed)).allSatisfy(result -> {
            assertThat(result.isCreated()).isFalse();
            assertThat(result.getRefundAttemptId()).isEqualTo(refundAttemptId);
            assertThat(result.getRequestedAt()).isEqualTo(START);
        });
        assertThat(checking.getStatus()).isEqualTo("CHECKING");
        assertThat(closed.getStatus()).isEqualTo("COMPLETED");
        verify(payments, times(1)).requestRefund(any(), any(), any(), anyInt());
        assertThat(fixture.count("pass_refund")).isOne();
    }

    @Test
    @DisplayName("F-BIL-04 A1 거절된 요청을 같은 고유값으로 다시 보내면 새로 접수하지 않고 거절로 답한다")
    void answersRejectedRequest() {
        fixture.addPaidPass("P1", "U1", "001", null);
        answer((id, amount) -> rejected(id, "P1"));
        refundPass.execute(command("K1", "P1"));

        assertThat(refundPass.execute(command("K1", "P1")).getStatus()).isEqualTo("REJECTED");

        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "ISSUED");
        assertThat(fixture.count("pass_refund")).isOne();
    }

    @Test
    @DisplayName("API-BIL-05 같은 고유값에 다른 이용권이 오면 처음 환불을 두고 거절하며, 다른 회원의 같은 고유값은 따로 본다")
    void refusesOtherPassWithSameKey() {
        fixture.addPaidPass("P1", "U1", "001", null);
        fixture.addPaidPass("P2", "U1", "002", null);
        fixture.addPaidPass("P3", "U3", "001", null);
        answer((id, amount) -> null);
        refundPass.execute(command("K1", "P1"));

        refused("P2", BillingErrorCode.BIL_KEY_CONFLICT);
        RefundPassResult other = refundPass.execute(RefundPassCommand.builder()
                .userId("U3")
                .requestKey("K1")
                .passId("P3")
                .build());

        assertThat(other.isCreated()).isTrue();
        assertThat(fixture.texts("SELECT status FROM pass WHERE pass_id = 'P2'"))
                .containsExactly("ISSUED");
    }

    static List<Arguments> unrefundable() {
        return List.of(
                Arguments.of("발급 상태가 아님", "UPDATE pass SET status = 'REFUNDING'", "BIL_PASS_NOT_REFUNDABLE"),
                Arguments.of(
                        "이미 환불됨", "UPDATE pass SET status = 'REFUNDED', ended_at = now()", "BIL_PASS_NOT_REFUNDABLE"),
                Arguments.of("소멸됨", "UPDATE pass SET status = 'VOID', ended_at = now()", "BIL_PASS_NOT_REFUNDABLE"),
                Arguments.of(
                        "만료됨",
                        "UPDATE pass SET valid_use_count = 1, started_at = '2026-11-24T09:00:00+09', expires_at = '2026-12-24T09:00:00+09'",
                        "BIL_PASS_NOT_REFUNDABLE"),
                Arguments.of(
                        "신청 기한이 지남", "UPDATE pass SET paid_at = '2026-12-17T09:00:00+09'", "BIL_PASS_NOT_REFUNDABLE"),
                Arguments.of(
                        "부분환불을 하지 않음",
                        "UPDATE pass SET partial_refund = 'NONE', valid_use_count = 1, started_at = '2026-12-23T09:00:00+09', expires_at = '2027-01-22T09:00:00+09'",
                        "BIL_PASS_NOT_REFUNDABLE"),
                Arguments.of(
                        "계산한 금액이 0원",
                        "UPDATE pass SET valid_use_count = 1, started_at = '2026-11-25T08:59:59+09', expires_at = '2026-12-25T08:59:59+09'",
                        "BIL_PASS_NOT_REFUNDABLE"),
                Arguments.of(
                        "0원 이용권",
                        "UPDATE pass SET price = 0, payment_id = NULL, payment_item_id = NULL",
                        "BIL_PASS_NOT_REFUNDABLE"),
                Arguments.of("다른 회원의 이용권", "UPDATE pass SET user_id = 'U9'", "BIL_PASS_NOT_FOUND"),
                Arguments.of("없는 이용권", "DELETE FROM pass", "BIL_PASS_NOT_FOUND"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unrefundable")
    @DisplayName("F-BIL-04 E1 환불할 수 없는 이용권이면 사유로 거절하고 아무것도 남기지 않는다")
    void refusesUnrefundable(String situation, String change, BillingErrorCode expected) {
        fixture.addPaidPass("P1", "U1", "001", null);
        jdbc.sql(change).update();
        List<String> before = fixture.texts("SELECT status FROM pass");

        refused("P1", expected);

        assertThat(fixture.texts("SELECT status FROM pass")).isEqualTo(before);
        assertThat(fixture.count("pass_refund")).isZero();
        verifyNoInteractions(payments);
    }

    @Test
    @DisplayName("F-BIL-04 E1·R-BIL-08 승계 이용권은 기존 운영기관에 문의하게 거절한다")
    void refusesSuccessionPass() {
        jdbc.sql("""
                INSERT INTO succession_request
                    (request_id, user_id, tenant_id, source_system_id, source_pass_id, content_hash, product_name,
                     is_used, ride_minutes, valid_days, source_status, outcome, succession_id, initial_state,
                     current_state, received_at, issued_at)
                VALUES ('RQ', 'U1', '001', 'OLD', 'RQ', 'H', '옛 30일권', false, 60, 30, 'ACTIVE', 'STORED', 'S1',
                        'ISSUED', 'ISSUED', :now, :now)
                """).param("now", START).update();
        jdbc.sql("""
                INSERT INTO pass
                    (pass_id, user_id, tenant_id, issue_type, succession_request_id, product_name, price, ride_minutes,
                     valid_days, issued_at, status)
                VALUES ('P1', 'U1', '001', 'SUCCESSION', 'RQ', '옛 30일권', 0, 60, 30, :now, 'ISSUED')
                """).param("now", START).update();

        refused("P1", BillingErrorCode.BIL_SUCCESSION_PASS_NOT_REFUNDABLE);
    }

    @ParameterizedTest
    @CsvSource({"MARKED, BIL_PASS_IN_USE", "USED, BIL_PASS_IN_USE", "RELEASED, ", "INVALID, "})
    @DisplayName("F-BIL-04 E1 해제를 기다리는 사용 표시나 요금이 확정되지 않은 대여가 있으면 거절하고, 끝난 기록만 있으면 받는다")
    void refusesWhileInUse(String usage, BillingErrorCode expected) {
        fixture.addPaidPass("P1", "U1", "001", null);
        fixture.addUsage("001-RQ1", "P1", "U1", "001", usage);
        answer((id, amount) -> null);

        if (expected == null) {
            assertThat(refundPass.execute(command("K1", "P1")).getStatus()).isEqualTo("CHECKING");
        } else {
            refused("P1", expected);
            assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "ISSUED");
        }
    }

    @ParameterizedTest
    @CsvSource({"PROCESSING, true", "CONFIRMED, true", "CANCELED, false"})
    @DisplayName("F-BIL-04 E1·R-BIL-05 탈퇴 처리 중이거나 탈퇴가 확정된 회원은 거절하고, 취소된 탈퇴는 막지 않는다")
    void refusesWithdrawing(String lockStatus, boolean isRefused) {
        fixture.addPaidPass("P1", "U1", "001", null);
        fixture.addWithdrawalLock("U1", "W1", lockStatus);
        answer((id, amount) -> null);

        if (isRefused) {
            refused("P1", BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS);
        } else {
            assertThat(refundPass.execute(command("K1", "P1")).getStatus()).isEqualTo("CHECKING");
        }
    }

    @Test
    @DisplayName("F-BIL-04 3단계·D-BIL-67 응답을 기다리는 동안 이벤트가 먼저 거절을 반영했으면 거절로 답하고 알림도 한 번 보낸다")
    void answersEventResult() {
        fixture.addPaidPass("P1", "U1", "001", null);
        answer((id, amount) -> {
            applyPassRefundResult.execute(failedByEvent(id, "P1"));
            return null;
        });

        RefundPassResult result = refundPass.execute(command("K1", "P1"));

        assertThat(result.getStatus()).isEqualTo("REJECTED");
        assertThat(result.getFailReason()).isEqualTo("CANCEL_DECLINED");
        assertThat(fixture.row("SELECT * FROM pass_refund")).containsEntry("is_processing_guided", false);
        assertThat(alertTypes()).containsExactly("BIL_PASS_REFUND_FAILED");
    }

    @Test
    @DisplayName("F-BIL-04 A1·D-BIL-47 응답을 기다리는 동안 같은 요청에 확인 중으로 답했으면 거절된 것을 알린다")
    void alertsRejectionGuidedMeanwhile() {
        fixture.addPaidPass("P1", "U1", "001", null);
        answer((id, amount) -> {
            assertThat(refundPass.execute(command("K1", "P1")).getStatus()).isEqualTo("CHECKING");
            return rejected(id, "P1");
        });

        assertThat(refundPass.execute(command("K1", "P1")).getStatus()).isEqualTo("REJECTED");

        assertThat(alertTypes()).containsExactly("BIL_PASS_REFUND_FAILED");
    }

    /** @param result 환불 시도 번호와 금액으로 만든 payment의 답. null이면 결과를 모른다 */
    private void answer(BiFunction<String, Integer, ApplyRefundResultCommand> result) {
        // when으로 바꾸면 앞에서 정한 답을 한 번 부른다
        doAnswer(call -> Optional.ofNullable(result.apply(call.getArgument(0), call.getArgument(3))))
                .when(payments)
                .requestRefund(any(), any(), any(), anyInt());
    }

    private void refused(String passId, BillingErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> refundPass.execute(command("K1", passId)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private List<String> alertTypes() {
        return OutboxEvents.ofType(jdbc, "EV-BIL-03").stream()
                .map(alert -> alert.payload().get("alertType").asString())
                .toList();
    }

    static RefundPassCommand command(String requestKey, String passId) {
        return RefundPassCommand.builder()
                .userId("U1")
                .requestKey(requestKey)
                .passId(passId)
                .build();
    }

    private static Timestamp at(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
