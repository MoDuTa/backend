package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.approval;
import static com.moduta.payment.PaymentTestConfig.sinceStart;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.payment.MockCard;
import java.time.Duration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@PaymentTest
class ExpirePaymentsTest {

    @Autowired
    ExpirePayments expirePayments;

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Flyway flyway;

    @Autowired
    PaymentFixture fixture;

    @Test
    @DisplayName("F-PAY-07 1단계 유효 시각이 10초 지난 결제 대기를 만료로 끝내고 EV-PAY-01을 보낸다")
    void expires() {
        String paymentId = fixture.addPending(3000);

        clock.advance(Duration.ofSeconds(189));
        expirePayments.execute();
        assertThat(fixture.payment(paymentId)).containsEntry("status", "PENDING");

        clock.advance(Duration.ofSeconds(1));
        expirePayments.execute();
        assertThat(fixture.payment(paymentId)).containsEntry("status", "EXPIRED");
        assertThat(sinceStart(fixture.payment(paymentId), "closed_at")).isEqualTo(Duration.ofSeconds(190));
        assertThat(fixture.histories(paymentId)).containsExactly(">PENDING BILLING", "PENDING>EXPIRED SYSTEM");
        assertThat(fixture.closedEvents()).singleElement().satisfies(event -> {
            assertThat(event.messageKey()).isEqualTo(paymentId);
            assertThat(event.payload().get("status").asString()).isEqualTo("EXPIRED");
            assertThat(event.payload().get("mileageLastSeq").isNull()).isTrue();
        });
        verifyNoInteractions(simulator);
    }

    @Test
    @DisplayName("D-PAY-18 보류를 요청한 적이 있는 결제가 만료되면 마일리지 마지막 차수를 담는다")
    void carriesMileageLastSeq() {
        String paymentId = fixture.addPending(3000);
        hold(MileageHoldResult.UNAVAILABLE);
        requestPaymentApproval.execute(approval(paymentId, 900, MockCard.APPROVE));
        requestPaymentApproval.execute(approval(paymentId, 500, MockCard.APPROVE));

        clock.advance(Duration.ofMinutes(4));
        expirePayments.execute();

        assertThat(fixture.closedEvents())
                .singleElement()
                .satisfies(event -> assertThat(
                                event.payload().get("mileageLastSeq").asInt())
                        .isEqualTo(2));
    }

    @Test
    @DisplayName("D-PAY-25 유효 시각 직전에 받은 승인 요청이 mileage의 답을 기다리는 동안에는 만료하지 않아 결제가 이어진다")
    void waitsForApprovalInProgress() {
        String paymentId = fixture.addPending(3000);
        clock.advance(Duration.ofSeconds(179));
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenAnswer(call -> {
                    clock.advance(Duration.ofSeconds(3));
                    expirePayments.execute();
                    return MileageHoldResult.HELD;
                });
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.APPROVED);

        assertThat(requestPaymentApproval
                        .execute(approval(paymentId, 900, MockCard.APPROVE))
                        .getStatus())
                .isEqualTo("SUCCEEDED");
    }

    @Test
    @DisplayName("R-PAY-03 카드 승인을 요청한 결제는 유효 시각이 지나도 만료하지 않는다")
    void keepsApproving() {
        String paymentId = fixture.addPending(3000);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.UNKNOWN);
        requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE));

        clock.advance(Duration.ofMinutes(10));
        expirePayments.execute();

        assertThat(fixture.payment(paymentId)).containsEntry("status", "APPROVING");
        assertThat(fixture.closedEvents()).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-07 1단계 한 번에 고르는 100건을 넘어도 같은 회차에 모두 만료한다")
    void expiresMoreThanOneBatch() {
        jdbc.sql("""
                        INSERT INTO payment
                            (payment_id, source_type, source_id, tenant_id, user_id, amount, card_amount, status, expires_at)
                        SELECT 'P' || n, 'PASS_PURCHASE', 'S' || n, CASE WHEN n > 100 THEN '002' ELSE '001' END,
                               'U1', 1000, 1000, 'PENDING', TIMESTAMPTZ '2026-12-19 10:00:00+09'
                        FROM generate_series(1, 101) n
                        """).update();

        clock.advance(Duration.ofSeconds(10));
        expirePayments.execute();

        assertThat(fixture.closedEvents()).hasSize(101);
        assertThat(jdbc.sql("SELECT DISTINCT status FROM payment")
                        .query(String.class)
                        .list())
                .containsExactly("EXPIRED");
    }

    @Test
    @DisplayName("F-PAY-07 1단계 만료하지 못한 결제가 100건 쌓여 앞자리를 차지해도 같은 회차에 나머지를 만료한다")
    void continuesPastFailures() {
        jdbc.sql("""
                        INSERT INTO payment
                            (payment_id, source_type, source_id, tenant_id, user_id, amount, card_amount, status, expires_at)
                        SELECT CASE WHEN n > 100 THEN 'P' ELSE 'BAD' END || n, 'PASS_PURCHASE', 'S' || n, '001',
                               'U1', 1000, 1000, 'PENDING',
                               TIMESTAMPTZ '2026-12-19 10:00:00+09' + n * INTERVAL '1 millisecond'
                        FROM generate_series(1, 250) n
                        """).update();
        clock.advance(Duration.ofSeconds(20));

        rejectingHistoryOfBadPayments(expirePayments::execute);

        assertThat(jdbc.sql("SELECT payment_id FROM payment WHERE status = 'PENDING'")
                        .query(String.class)
                        .list())
                .hasSize(100)
                .allMatch(paymentId -> paymentId.startsWith("BAD"));
        assertThat(fixture.closedEvents()).hasSize(150);
    }

    @RepeatedTest(5)
    @DisplayName("NF-PAY-02 두 pod가 함께 만료해도 이력과 EV-PAY-01은 하나씩만 남는다")
    void expiresOnce() {
        String paymentId = fixture.addPending(3000);
        clock.advance(Duration.ofMinutes(4));

        assertThat(ConcurrentCalls.twice(() -> {
                    expirePayments.execute();
                    return true;
                }))
                .allSatisfy(outcome -> assertThat(outcome.error()).isNull());

        assertThat(fixture.closedEvents()).hasSize(1);
        assertThat(fixture.histories(paymentId)).hasSize(2);
    }

    /** 번호가 BAD로 시작하는 결제는 이력을 저장하지 못해 만료가 되돌아간다. */
    private void rejectingHistoryOfBadPayments(Runnable work) {
        JdbcClient owner = JdbcClient.create(flyway.getConfiguration().getDataSource());
        owner.sql("""
                        CREATE FUNCTION central_payment.reject_bad_history() RETURNS trigger LANGUAGE plpgsql AS $$
                        BEGIN
                            RAISE EXCEPTION 'rejected by test';
                        END $$
                        """).update();
        owner.sql("""
                        CREATE TRIGGER trg_reject_bad BEFORE INSERT ON central_payment.status_history
                        FOR EACH ROW WHEN (NEW.target_id LIKE 'BAD%')
                        EXECUTE FUNCTION central_payment.reject_bad_history()
                        """).update();
        try {
            work.run();
        } finally {
            owner.sql("DROP FUNCTION central_payment.reject_bad_history() CASCADE")
                    .update();
        }
    }

    private void hold(MileageHoldResult result) {
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(result);
    }
}
