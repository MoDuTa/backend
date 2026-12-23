package com.moduta.simulator.application.pg;

import static com.moduta.simulator.application.pg.PgCommands.approve;
import static com.moduta.simulator.application.pg.PgTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.pg.PgTestConfig.PgFixture;
import com.moduta.simulator.application.pg.dto.ApprovePaymentResult;
import com.moduta.simulator.application.pg.dto.GetMockPaymentResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.pg.MockCard;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(PgTestConfig.class)
class ApprovePaymentTest {

    @Autowired
    ApprovePayment approvePayment;

    @Autowired
    GetMockPayment getMockPayment;

    @Autowired
    PgFixture fixture;

    @Autowired
    MovableClock clock;

    @ParameterizedTest
    @CsvSource({"APPROVE, APPROVED", "DECLINE, DECLINED"})
    @DisplayName("F-SIM-12 승인·거절 카드는 결과를 기록하고 바로 답한다")
    void answersResult(MockCard card, String result) {
        clock.moveTo(START.toZonedDateTime());

        ApprovePaymentResult answer =
                approvePayment.execute(approve("P1", 1000, card)).orElseThrow();

        assertThat(answer.getResult()).isEqualTo(result);
        assertThat(answer.getAmount()).isEqualTo(1000);
        assertThat(answer.getRequestedAt()).isEqualTo(START);
        assertThat(getMockPayment.execute("P1").orElseThrow().getResult()).isEqualTo(result);
    }

    @ParameterizedTest
    @CsvSource({"NO_RESPONSE_APPROVE, APPROVED", "NO_RESPONSE_DECLINE, DECLINED"})
    @DisplayName("F-SIM-12 응답 없음 카드는 결과를 기록하고 답하지 않으며, 다시 와도 답하지 않는다")
    void recordsWithoutAnswer(MockCard card, String result) {
        assertThat(approvePayment.execute(approve("P1", 1000, card))).isEmpty();
        assertThat(approvePayment.execute(approve("P1", 1000, card))).isEmpty();

        assertThat(fixture.count("mock_payment")).isOne();
        assertThat(getMockPayment.execute("P1").orElseThrow().getResult()).isEqualTo(result);
    }

    @Test
    @DisplayName("F-SIM-12 요청 도달 실패 카드는 기록하지 않고 답하지 않는다")
    void ignoresUnreachable() {
        assertThat(approvePayment.execute(approve("P1", 1000, MockCard.UNREACHABLE)))
                .isEmpty();

        assertThat(fixture.count("mock_payment")).isZero();
        assertThat(getMockPayment.execute("P1").orElseThrow().getResult()).isEqualTo("NOT_FOUND");
    }

    @Test
    @DisplayName("F-SIM-12 늦은 승인 카드는 답하지 않고 다시 와도 처음 받은 시각을 바꾸지 않는다")
    void lateApprovalKeepsFirstTime() {
        clock.moveTo(START.toZonedDateTime());
        assertThat(approvePayment.execute(approve("P1", 1000, MockCard.LATE_APPROVE)))
                .isEmpty();
        clock.advance(Duration.ofMinutes(4));
        assertThat(approvePayment.execute(approve("P1", 1000, MockCard.LATE_APPROVE)))
                .isEmpty();
        clock.advance(Duration.ofMinutes(1));

        GetMockPaymentResult found = getMockPayment.execute("P1").orElseThrow();
        assertThat(found.getResult()).isEqualTo("APPROVED");
        assertThat(found.getRequestedAt()).isEqualTo(START);
    }

    @Test
    @DisplayName("F-SIM-12 같은 결제 번호가 다시 오면 나노초까지 처음 답과 같게 답한다")
    void repeatsFirstAnswer() {
        clock.moveTo(START.plusNanos(123_456_789).toZonedDateTime());
        ApprovePaymentResult first =
                approvePayment.execute(approve("P1", 1000, MockCard.APPROVE)).orElseThrow();
        clock.advance(Duration.ofMinutes(1));

        ApprovePaymentResult again =
                approvePayment.execute(approve("P1", 1000, MockCard.APPROVE)).orElseThrow();

        assertThat(again.getResult()).isEqualTo("APPROVED");
        assertThat(again.getRequestedAt()).isEqualTo(first.getRequestedAt()).isEqualTo(START.plusNanos(123_456_000));
        assertThat(fixture.count("mock_payment")).isOne();
    }

    @ParameterizedTest
    @CsvSource({
        "APPROVE, 2000, APPROVE",
        "APPROVE, 1000, DECLINE",
        "APPROVE, 1000, UNREACHABLE",
        "NO_RESPONSE_APPROVE, 2000, NO_RESPONSE_APPROVE",
        "LATE_APPROVE, 1000, APPROVE"
    })
    @DisplayName("F-SIM-12 E3 같은 결제 번호에 금액이나 카드가 다르면 409이고 처음 거래는 그대로다")
    void rejectsDifferentRequest(MockCard firstCard, int amount, MockCard card) {
        fixture.pay("P1", 1000, firstCard);

        assertThatThrownBy(() -> approvePayment.execute(approve("P1", amount, card)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_PAYMENT_MISMATCH));
        assertThat(fixture.jdbc()
                        .sql("SELECT mock_card || amount FROM mock_payment")
                        .query(String.class)
                        .single())
                .isEqualTo(firstCard.name() + 1000);
    }

    @Test
    @DisplayName("F-SIM-12 E2 전체 응답 없음 재현 중에는 새 거래를 남기지 않고, 끈 뒤 같은 번호는 새 요청으로 처리한다")
    void ignoresAllWhileTurnedOn() {
        fixture.approve("OLD", 1000);
        fixture.turnOn("ALL_NO_RESPONSE");

        assertThat(approvePayment.execute(approve("P1", 1000, MockCard.APPROVE)))
                .isEmpty();
        assertThat(approvePayment.execute(approve("OLD", 1000, MockCard.APPROVE)))
                .isEmpty();
        assertThat(approvePayment.execute(approve("OLD", 9000, MockCard.APPROVE)))
                .isEmpty();
        assertThat(approvePayment.execute(approve("OLD", 1000, MockCard.UNREACHABLE)))
                .isEmpty();
        assertThat(fixture.count("mock_payment")).isOne();

        fixture.turnOffAll();
        assertThat(approvePayment.execute(approve("P1", 3000, MockCard.DECLINE)))
                .hasValueSatisfying(answer -> assertThat(answer.getResult()).isEqualTo("DECLINED"));
    }
}
