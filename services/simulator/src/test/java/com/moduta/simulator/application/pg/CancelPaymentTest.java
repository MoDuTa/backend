package com.moduta.simulator.application.pg;

import static com.moduta.simulator.application.pg.PgCommands.cancel;
import static com.moduta.simulator.application.pg.PgTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.pg.PgTestConfig.PgFixture;
import com.moduta.simulator.application.pg.dto.CancelPaymentCommand;
import com.moduta.simulator.application.pg.dto.CancelPaymentResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.pg.MockCard;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(PgTestConfig.class)
class CancelPaymentTest {

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    GetMockCancel getMockCancel;

    @Autowired
    PgFixture fixture;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("F-SIM-12 승인액 안에서 여러 번 부분 취소하고 누계를 답한다")
    void cancelsPartially() {
        clock.moveTo(START.toZonedDateTime());
        fixture.approve("P1", 1000);

        CancelPaymentResult first = answer(cancel("R1", "P1", 300));
        CancelPaymentResult second = answer(cancel("R2", "P1", 700));

        assertThat(first.getResult()).isEqualTo("CANCELED");
        assertThat(first.getDeclineReason()).isNull();
        assertThat(first.getCanceledTotal()).isEqualTo(300);
        assertThat(first.getProcessedAt()).isEqualTo(START);
        assertThat(second.getResult()).isEqualTo("CANCELED");
        assertThat(second.getCanceledTotal()).isEqualTo(1000);
    }

    @Test
    @DisplayName("F-SIM-12 답하지 않은 승인도 기록에 보이면 취소한다")
    void cancelsUnansweredApproval() {
        fixture.pay("P1", 1000, MockCard.NO_RESPONSE_APPROVE);

        assertThat(answer(cancel("R1", "P1", 1000)).getResult()).isEqualTo("CANCELED");
    }

    @ParameterizedTest
    @ValueSource(ints = {701, Integer.MAX_VALUE})
    @DisplayName("F-SIM-12 E1 누계가 승인액을 넘으면 OVER_AMOUNT로 거절하고 누계는 그대로다")
    void declinesOverAmount(int cancelAmount) {
        fixture.approve("P1", 1000);
        answer(cancel("R1", "P1", 300));

        CancelPaymentResult declined = answer(cancel("R2", "P1", cancelAmount));

        assertThat(declined.getResult()).isEqualTo("CANCEL_DECLINED");
        assertThat(declined.getDeclineReason()).isEqualTo("OVER_AMOUNT");
        assertThat(declined.getCanceledTotal()).isEqualTo(300);
        assertThat(fixture.canceledTotal("P1")).isEqualTo(300);
        assertThat(getMockCancel.execute("R2").orElseThrow().getDeclineReason()).isEqualTo("OVER_AMOUNT");
    }

    @Test
    @DisplayName("F-SIM-12 E1 거절된 결제의 취소는 NOT_APPROVED이고 누계는 0이다")
    void declinesForDeclinedPayment() {
        fixture.pay("P1", 1000, MockCard.DECLINE);

        CancelPaymentResult declined = answer(cancel("R1", "P1", 2000));

        assertThat(declined.getDeclineReason()).isEqualTo("NOT_APPROVED");
        assertThat(declined.getCanceledTotal()).isZero();
    }

    @Test
    @DisplayName("F-SIM-12 E1 기록이 없는 결제의 취소는 NOT_APPROVED이고 누계는 null이다")
    void declinesForUnknownPayment() {
        CancelPaymentResult declined = answer(cancel("R1", "NONE", 100));

        assertThat(declined.getDeclineReason()).isEqualTo("NOT_APPROVED");
        assertThat(declined.getCanceledTotal()).isNull();
    }

    @Test
    @DisplayName("F-SIM-12 다른 pod의 시계가 조금 늦어도 이미 답한 승인은 취소한다")
    void cancelsEvenIfClockIsBehind() {
        clock.moveTo(START.toZonedDateTime());
        fixture.approve("P1", 1000);
        clock.advance(Duration.ofMillis(-100));

        CancelPaymentResult canceled = answer(cancel("R1", "P1", 300));

        assertThat(canceled.getResult()).isEqualTo("CANCELED");
        assertThat(canceled.getCanceledTotal()).isEqualTo(300);
        assertThat(answer(cancel("R2", "P1", 800)).getDeclineReason()).isEqualTo("OVER_AMOUNT");
    }

    @Test
    @DisplayName("F-SIM-12 늦은 승인은 5분 전에는 거절하고 5분부터 취소한다. 앞서 거절한 환불 번호의 결과는 그대로다")
    void lateApprovalIsCancelableAfterDelay() {
        clock.moveTo(START.toZonedDateTime());
        fixture.pay("P1", 1000, MockCard.LATE_APPROVE);
        clock.advance(Duration.ofMinutes(5).minusNanos(1000));
        CancelPaymentResult early = answer(cancel("R1", "P1", 400));
        assertThat(early.getDeclineReason()).isEqualTo("NOT_APPROVED");
        assertThat(early.getCanceledTotal()).isNull();

        clock.advance(Duration.ofNanos(1000));
        CancelPaymentResult canceled = answer(cancel("R2", "P1", 400));
        assertThat(canceled.getResult()).isEqualTo("CANCELED");
        assertThat(canceled.getCanceledTotal()).isEqualTo(400);

        CancelPaymentResult again = answer(cancel("R1", "P1", 400));
        assertThat(again.getDeclineReason()).isEqualTo("NOT_APPROVED");
        assertThat(again.getCanceledTotal()).isEqualTo(400);
    }

    @Test
    @DisplayName("F-SIM-12 같은 환불 번호가 다시 오면 처음 결과와 지금 누계로 답하고 다시 취소하지 않는다")
    void repeatsFirstResult() {
        clock.moveTo(START.plusNanos(123_456_789).toZonedDateTime());
        fixture.approve("P1", 1000);
        CancelPaymentResult first = answer(cancel("R1", "P1", 300));
        answer(cancel("R2", "P1", 200));
        clock.advance(Duration.ofMinutes(1));

        CancelPaymentResult again = answer(cancel("R1", "P1", 300));

        assertThat(again.getResult()).isEqualTo("CANCELED");
        assertThat(again.getProcessedAt()).isEqualTo(first.getProcessedAt());
        assertThat(again.getCanceledTotal()).isEqualTo(500);
        assertThat(fixture.canceledTotal("P1")).isEqualTo(500);
    }

    @ParameterizedTest
    @CsvSource({"P1, 200, false", "P2, 300, false", "P1, 200, true"})
    @DisplayName("F-SIM-12 같은 환불 번호에 결제 번호나 취소액이 다르면 409이고, 답하지 않은 취소도 같다")
    void rejectsDifferentRequest(String paymentId, int cancelAmount, boolean isFirstUnanswered) {
        fixture.approve("P1", 1000);
        fixture.approve("P2", 1000);
        if (isFirstUnanswered) {
            fixture.turnOn("CANCEL_NO_RESPONSE");
        }
        cancelPayment.execute(cancel("R1", "P1", 300));

        assertThatThrownBy(() -> cancelPayment.execute(cancel("R1", paymentId, cancelAmount)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_CANCEL_MISMATCH));
        assertThat(fixture.canceledTotal("P1")).isEqualTo(300);
        assertThat(fixture.canceledTotal("P2")).isZero();
    }

    @Test
    @DisplayName("F-SIM-12 취소 거절 재현은 원 결제와 상관없이 ANOMALY로 거절하고, 끈 뒤 같은 번호가 와도 결과가 같다")
    void declinesByAnomaly() {
        fixture.approve("P1", 1000);
        fixture.turnOn("CANCEL_DECLINE");
        assertThat(answer(cancel("R1", "P1", 300)).getDeclineReason()).isEqualTo("ANOMALY");
        assertThat(answer(cancel("R2", "NONE", 300)).getDeclineReason()).isEqualTo("ANOMALY");
        assertThat(fixture.canceledTotal("P1")).isZero();

        fixture.turnOffAll();
        assertThat(answer(cancel("R1", "P1", 300)).getDeclineReason()).isEqualTo("ANOMALY");
        assertThat(answer(cancel("R3", "P1", 300)).getResult()).isEqualTo("CANCELED");
    }

    @Test
    @DisplayName("F-SIM-12 이미 취소한 환불 번호는 취소 거절 재현 중에 다시 와도 처음 결과로 답한다")
    void answersAgainDuringDecline() {
        fixture.approve("P1", 1000);
        answer(cancel("R1", "P1", 300));
        fixture.turnOn("CANCEL_DECLINE");

        assertThat(answer(cancel("R1", "P1", 300)).getResult()).isEqualTo("CANCELED");
    }

    @Test
    @DisplayName("F-SIM-12 취소 응답 없음 재현은 취소를 기록하고 답하지 않으며, 끈 뒤 같은 번호가 와도 답하지 않는다")
    void cancelsWithoutAnswer() {
        fixture.approve("P1", 1000);
        fixture.turnOn("CANCEL_NO_RESPONSE");
        assertThat(cancelPayment.execute(cancel("R1", "P1", 300))).isEmpty();
        assertThat(fixture.canceledTotal("P1")).isEqualTo(300);

        fixture.turnOffAll();
        assertThat(cancelPayment.execute(cancel("R1", "P1", 300))).isEmpty();
        assertThat(fixture.canceledTotal("P1")).isEqualTo(300);
        assertThat(getMockCancel.execute("R1").orElseThrow().getResult()).isEqualTo("CANCELED");
    }

    @Test
    @DisplayName("F-SIM-12 이미 답한 취소는 취소 응답 없음 재현 중에 다시 와도 처음 결과로 답한다")
    void answersAgainDuringNoResponse() {
        fixture.approve("P1", 1000);
        answer(cancel("R1", "P1", 300));
        fixture.turnOn("CANCEL_NO_RESPONSE");

        assertThat(answer(cancel("R1", "P1", 300)).getResult()).isEqualTo("CANCELED");
    }

    @Test
    @DisplayName("F-SIM-12 취소 거절과 취소 응답 없음을 함께 켜면 ANOMALY로 기록하고 답하지 않는다")
    void declinesWithoutAnswer() {
        fixture.approve("P1", 1000);
        fixture.turnOn("CANCEL_DECLINE");
        fixture.turnOn("CANCEL_NO_RESPONSE");

        assertThat(cancelPayment.execute(cancel("R1", "P1", 300))).isEmpty();
        assertThat(fixture.cancel("R1"))
                .containsEntry("result", "CANCEL_DECLINED")
                .containsEntry("decline_reason", "ANOMALY")
                .containsEntry("is_responded", false);
        assertThat(fixture.canceledTotal("P1")).isZero();
    }

    @Test
    @DisplayName("F-SIM-12 E2 전체 응답 없음 재현 중에는 취소하지 않고, 끈 뒤 같은 번호는 새 요청으로 처리한다")
    void ignoresAllWhileTurnedOn() {
        fixture.approve("P1", 1000);
        answer(cancel("R1", "P1", 300));
        fixture.turnOn("ALL_NO_RESPONSE");

        assertThat(cancelPayment.execute(cancel("R1", "P1", 300))).isEmpty();
        assertThat(cancelPayment.execute(cancel("R1", "P1", 999))).isEmpty();
        assertThat(cancelPayment.execute(cancel("R2", "P1", 200))).isEmpty();
        assertThat(fixture.count("mock_cancel")).isOne();
        assertThat(fixture.canceledTotal("P1")).isEqualTo(300);

        fixture.turnOffAll();
        assertThat(answer(cancel("R2", "P1", 200)).getCanceledTotal()).isEqualTo(500);
    }

    private CancelPaymentResult answer(CancelPaymentCommand command) {
        return cancelPayment.execute(command).orElseThrow();
    }
}
