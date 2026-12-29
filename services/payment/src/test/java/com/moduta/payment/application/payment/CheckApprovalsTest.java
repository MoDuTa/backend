package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.PaymentTestConfig.approval;
import static com.moduta.payment.PaymentTestConfig.sinceStart;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.port.ApprovalLookupResult;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.payment.MockCard;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PAY-07 2단계와 거래 없음으로 끝낸 결제의 재조회. */
@PaymentTest
class CheckApprovalsTest {

    @Autowired
    CheckApprovals checkApprovals;

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    PaymentRepository payments;

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PaymentFixture fixture;

    @Test
    @DisplayName("F-PAY-07 2단계 답을 받지 못한 승인은 1분 뒤부터 조회하고, 승인이면 성공으로 끝내 EV-PAY-01을 보낸다")
    void confirmsApproved() {
        String paymentId = approveWithoutAnswer("S1", "001");
        lookup(ApprovalLookupResult.APPROVED);

        clock.advance(Duration.ofSeconds(59));
        checkApprovals.execute();
        verify(simulator, never()).findApproval(anyString());

        clock.advance(Duration.ofSeconds(1));
        checkApprovals.execute();
        Map<String, Object> saved = fixture.payment(paymentId);
        assertThat(saved)
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("fail_reason", null)
                .containsEntry("next_check_at", null)
                .containsEntry("late_check_at", null);
        assertThat(sinceStart(saved, "closed_at")).isEqualTo(Duration.ofMinutes(1));
        assertThat(fixture.histories(paymentId))
                .containsExactly(">PENDING BILLING", "PENDING>APPROVING CITIZEN U1", "APPROVING>SUCCEEDED SYSTEM");
        assertThat(fixture.closedEvents()).singleElement().satisfies(event -> {
            assertThat(event.payload().get("status").asString()).isEqualTo("SUCCEEDED");
            assertThat(event.payload().get("mileageLastSeq").asInt()).isEqualTo(1);
            assertThat(event.payload().get("items").get(0).get("cardAmount").asInt())
                    .isEqualTo(2100);
        });
    }

    @Test
    @DisplayName("F-PAY-07 2단계 거절이면 실패로 끝내고 다시 조회하지 않는다")
    void confirmsDeclined() {
        String paymentId = approveWithoutAnswer("S1", "001");
        lookup(ApprovalLookupResult.DECLINED);

        clock.advance(Duration.ofMinutes(1));
        checkApprovals.execute();

        assertThat(fixture.payment(paymentId))
                .containsEntry("status", "FAILED")
                .containsEntry("fail_reason", "DECLINED")
                .containsEntry("late_check_at", null);
        assertThat(fixture.closedEvents()).hasSize(1);
    }

    @Test
    @DisplayName("F-PAY-07 2단계 승인 요청 뒤 1분이 지나도 거래가 없으면 실패로 끝내고 10분 뒤 한 번 더 조회한다")
    void failsWithoutTransaction() {
        String paymentId = approveWithoutAnswer("S1", "001");
        lookup(ApprovalLookupResult.NOT_FOUND);

        clock.advance(Duration.ofMinutes(1));
        checkApprovals.execute();

        Map<String, Object> saved = fixture.payment(paymentId);
        assertThat(saved).containsEntry("status", "FAILED").containsEntry("fail_reason", "NO_TRANSACTION");
        assertThat(sinceStart(saved, "late_check_at")).isEqualTo(Duration.ofMinutes(11));
        assertThat(fixture.closedEvents())
                .singleElement()
                .satisfies(event ->
                        assertThat(event.payload().get("status").asString()).isEqualTo("FAILED"));
    }

    @Test
    @DisplayName("R-PAY-03 거래가 없어도 승인 요청 뒤 1분이 지나지 않았으면 실패로 끝내지 않는다")
    void waitsUntilSettled() {
        String paymentId = approveWithoutAnswer("S1", "001");
        jdbc.sql("UPDATE payment SET next_check_at = approval_requested_at + INTERVAL '59 seconds'")
                .update();
        lookup(ApprovalLookupResult.NOT_FOUND);

        clock.advance(Duration.ofSeconds(59));
        checkApprovals.execute();

        assertThat(fixture.payment(paymentId))
                .containsEntry("status", "APPROVING")
                .containsEntry("check_count", 1);
        assertThat(fixture.closedEvents()).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-07 E1·E3 답이 없으면 승인 중으로 두고 간격을 늘려 확인하며, 10회를 넘은 때 한 번만 알린다")
    void widensIntervalAndAlertsOnce() {
        String paymentId = approveWithoutAnswer("S1", "001");
        lookup(ApprovalLookupResult.UNKNOWN);
        List<Duration> intervals = new ArrayList<>();

        for (int check = 1; check <= 12; check++) {
            intervals.add(checkAt(paymentId, "next_check_at"));
            assertThat(alerts()).as("%d회", check).hasSize(check > 10 ? 1 : 0);
        }

        assertThat(intervals.subList(0, 9)).containsOnly(Duration.ofMinutes(1));
        assertThat(intervals.subList(9, 12))
                .containsExactly(Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofHours(1));
        assertThat(fixture.payment(paymentId)).containsEntry("status", "APPROVING");
        OutboxEvents.Saved alert = alerts().getFirst();
        assertThat(alert.messageKey()).isEqualTo(paymentId);
        assertThat(alert.payload().get("alertType").asString()).isEqualTo("PAY_PAYMENT_UNRESOLVED");
        assertThat(alert.payload().get("businessId").asString()).isEqualTo(paymentId);
        assertThat(alert.payload().get("params").get("amount").asInt()).isEqualTo(2100);
        assertThat(alert.payload().get("params").get("checkCount").asInt()).isEqualTo(11);
        assertThat(alert.payload().get("params").has("refundId")).isFalse();
    }

    @Test
    @DisplayName("D-PAY-13 확인을 몇 번 못 했어도 승인을 요청한 뒤 20분이 지나면 한 번만 알린다")
    void alertsAfterTwentyMinutes() {
        String paymentId = approveWithoutAnswer("S1", "001");
        lookup(ApprovalLookupResult.UNKNOWN);

        clock.advance(Duration.ofMinutes(18));
        checkApprovals.execute();
        clock.advance(Duration.ofSeconds(119));
        checkApprovals.execute();
        assertThat(alerts()).isEmpty();

        clock.advance(Duration.ofMinutes(1));
        checkApprovals.execute();
        clock.advance(Duration.ofMinutes(1));
        checkApprovals.execute();

        assertThat(alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("causeId").asString()).isEqualTo("PAY_PAYMENT_UNRESOLVED:" + paymentId);
            assertThat(alert.payload().get("params").get("checkCount").asInt()).isEqualTo(3);
        });
        assertThat(fixture.payment(paymentId)).containsEntry("status", "APPROVING");
    }

    @Test
    @DisplayName("D-PAY-13 답이 10초씩 늦어 10번째 확인이 20분 직전에 끝나도 승인을 요청한 뒤 21분 안에 알린다")
    void alertsInTimeWhenTenthCheckIsJustBefore() {
        approveWithoutAnswer("S1", "001");
        when(simulator.findApproval(anyString())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(10));
            return ApprovalLookupResult.UNKNOWN;
        });

        for (int minute = 1; minute <= 40; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkApprovals.execute();
        }

        assertThat(alerts())
                .singleElement()
                .satisfies(alert -> assertThat(Duration.between(
                                START,
                                OffsetDateTime.parse(
                                        alert.payload().get("occurredAt").asString())))
                        .isBetween(Duration.ofMinutes(20), Duration.ofMinutes(21)));
    }

    @Test
    @DisplayName("D-PAY-13·25 거래 없음으로 끝낸 결제의 20분은 승인을 요청한 때가 아니라 재조회를 시작한 때부터 센다")
    void countsLateCheckFromItsStart() {
        String paymentId = failWithoutTransaction();
        lookup(ApprovalLookupResult.UNKNOWN);

        clock.advance(Duration.ofMinutes(28));
        checkApprovals.execute();
        clock.advance(Duration.ofSeconds(119));
        checkApprovals.execute();
        assertThat(alerts()).isEmpty();

        clock.advance(Duration.ofMinutes(1));
        checkApprovals.execute();
        assertThat(alerts())
                .singleElement()
                .satisfies(alert -> assertThat(alert.payload().get("causeId").asString())
                        .isEqualTo("PAY_PAYMENT_UNRESOLVED:" + paymentId));
        assertThat(fixture.payment(paymentId)).containsEntry("status", "FAILED");
    }

    @ParameterizedTest
    @EnumSource(
            value = ApprovalLookupResult.class,
            names = {"NOT_FOUND", "DECLINED"})
    @DisplayName("F-PAY-07 E2 10분 뒤에도 승인이 없으면 재조회를 마치고 아무것도 바꾸지 않는다")
    void finishesLateCheck(ApprovalLookupResult result) {
        String paymentId = failWithoutTransaction();
        lookup(result);

        clock.advance(Duration.ofMinutes(10));
        checkApprovals.execute();

        assertThat(fixture.payment(paymentId))
                .containsEntry("status", "FAILED")
                .containsEntry("fail_reason", "NO_TRANSACTION")
                .containsEntry("late_check_at", null);
        assertThat(fixture.count("abnormal_cancel")).isZero();
        assertThat(fixture.closedEvents()).hasSize(1);
    }

    @Test
    @DisplayName("D-PAY-25 재조회에 답이 없으면 확인 횟수를 이어 세어 다시 조회하고, 10회를 넘으면 한 번 알린다")
    void keepsLateCheckUntilAnswered() {
        String paymentId = failWithoutTransaction();
        lookup(ApprovalLookupResult.UNKNOWN);

        for (int check = 1; check <= 9; check++) {
            assertThat(checkAt(paymentId, "late_check_at")).isEqualTo(Duration.ofMinutes(1));
        }
        assertThat(checkAt(paymentId, "late_check_at")).isEqualTo(Duration.ofMinutes(10));
        assertThat(alerts()).isEmpty();
        assertThat(checkAt(paymentId, "late_check_at")).isEqualTo(Duration.ofHours(1));
        assertThat(checkAt(paymentId, "late_check_at")).isEqualTo(Duration.ofHours(1));

        assertThat(alerts())
                .singleElement()
                .satisfies(alert -> assertThat(alert.payload().get("causeId").asString())
                        .isEqualTo("PAY_PAYMENT_UNRESOLVED:" + paymentId));
        assertThat(fixture.payment(paymentId)).containsEntry("status", "FAILED");
    }

    @Test
    @DisplayName("R-PAY-03 거래 없음으로 끝낸 뒤 승인 응답이 늦게 와도 실패를 바꾸지 않고, 재조회가 늦은 승인을 찾는다")
    void ignoresLateApprovalResponse() {
        String paymentId = fixture.addPending(3000);
        lookup(ApprovalLookupResult.NOT_FOUND);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenAnswer(call -> {
            clock.advance(Duration.ofMinutes(1));
            checkApprovals.execute();
            return CardApprovalResult.APPROVED;
        });

        assertThat(requestPaymentApproval
                        .execute(approval(paymentId, 0, MockCard.APPROVE))
                        .getStatus())
                .isEqualTo("FAILED");
        assertThat(fixture.closedEvents()).hasSize(1);

        lookup(ApprovalLookupResult.APPROVED);
        clock.advance(Duration.ofMinutes(10));
        checkApprovals.execute();
        assertThat(fixture.abnormalCancel(paymentId)).containsEntry("amount", 3000);
    }

    @Test
    @DisplayName("D-PAY-13 결제 하나에서 예외가 나도 나머지를 확정하고, 그 결제는 다음 확인 시각으로 미룬다")
    void isolatesFailure() {
        String broken = approveWithoutAnswer("S1", "001");
        String normal = approveWithoutAnswer("S2", "001");
        when(simulator.findApproval(broken)).thenThrow(new IllegalStateException("시험"));
        when(simulator.findApproval(normal)).thenReturn(ApprovalLookupResult.APPROVED);

        clock.advance(Duration.ofMinutes(1));
        checkApprovals.execute();

        assertThat(fixture.payment(normal)).containsEntry("status", "SUCCEEDED");
        assertThat(fixture.payment(broken)).containsEntry("status", "APPROVING").containsEntry("check_count", 1);
    }

    @Test
    @DisplayName("D-PAY-13 조회할 결제와 만료할 결제는 지자체별로 번갈아 고른다")
    void picksTenantsInTurn() {
        approveWithoutAnswer("S1", "001");
        approveWithoutAnswer("S2", "001");
        approveWithoutAnswer("S3", "002");
        fixture.addPending("S4", "001", 1000);
        fixture.addPending("S5", "001", 1000);
        fixture.addPending("S6", "002", 1000);

        assertThat(payments.findDueChecks(START.plusMinutes(1), 2))
                .extracting(Payment::getTenantId)
                .containsExactlyInAnyOrder("001", "002");
        assertThat(payments.findExpired(START.plusMinutes(3), new String[0], 2))
                .extracting(Payment::getTenantId)
                .containsExactlyInAnyOrder("001", "002");
    }

    @RepeatedTest(5)
    @DisplayName("NF-PAY-02 두 pod가 같은 결제를 함께 확인해도 이력과 EV-PAY-01은 하나씩만 남는다")
    void reflectsOnce() {
        String paymentId = approveWithoutAnswer("S1", "001");
        lookup(ApprovalLookupResult.APPROVED);
        clock.advance(Duration.ofMinutes(1));

        checkTogether();

        assertThat(fixture.closedEvents()).hasSize(1);
        assertThat(fixture.histories(paymentId)).hasSize(3);
    }

    @RepeatedTest(5)
    @DisplayName("D-PAY-04 두 pod가 늦은 승인을 함께 찾아도 이상 취소는 하나만 만든다")
    void detectsLateApprovalOnce() {
        String paymentId = failWithoutTransaction();
        lookup(ApprovalLookupResult.APPROVED);
        clock.advance(Duration.ofMinutes(10));

        checkTogether();

        assertThat(fixture.count("abnormal_cancel")).isEqualTo(1);
        assertThat(fixture.histories("ABNORMAL_CANCEL", paymentId)).containsExactly(">PENDING SYSTEM");
    }

    private void checkTogether() {
        assertThat(ConcurrentCalls.twice(() -> {
                    checkApprovals.execute();
                    return true;
                }))
                .allSatisfy(outcome -> assertThat(outcome.error()).isNull());
    }

    /** 마일리지 900P와 카드 2,100원으로 승인을 요청했고 카드 승인의 답을 받지 못했다. */
    private String approveWithoutAnswer(String sourceId, String tenantId) {
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(MileageHoldResult.HELD);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.UNKNOWN);
        String paymentId = fixture.addPending(sourceId, tenantId, 3000);
        requestPaymentApproval.execute(approval(paymentId, 900, MockCard.APPROVE));
        return paymentId;
    }

    private String failWithoutTransaction() {
        String paymentId = approveWithoutAnswer("S1", "001");
        lookup(ApprovalLookupResult.NOT_FOUND);
        clock.advance(Duration.ofMinutes(1));
        checkApprovals.execute();
        return paymentId;
    }

    private void lookup(ApprovalLookupResult result) {
        when(simulator.findApproval(anyString())).thenReturn(result);
    }

    /** 이 컬럼의 시각이 되면 확인하고, 다음 확인까지의 간격을 돌려준다. */
    private Duration checkAt(String paymentId, String column) {
        Timestamp due = (Timestamp) fixture.payment(paymentId).get(column);
        clock.moveTo(due.toInstant().atZone(clock.getZone()));
        checkApprovals.execute();
        Timestamp next = (Timestamp) fixture.payment(paymentId).get(column);
        return Duration.between(due.toInstant(), next.toInstant());
    }

    private List<OutboxEvents.Saved> alerts() {
        return fixture.events("EV-COM-01");
    }
}
