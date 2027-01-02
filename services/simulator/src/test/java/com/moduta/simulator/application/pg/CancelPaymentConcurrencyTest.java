package com.moduta.simulator.application.pg;

import static com.moduta.simulator.application.pg.PgCommands.cancel;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.pg.PgTestConfig.PgFixture;
import com.moduta.simulator.domain.SimulatorErrorCode;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(PgTestConfig.class)
class CancelPaymentConcurrencyTest {

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    PgFixture fixture;

    @RepeatedTest(20)
    @DisplayName("F-SIM-12 같은 환불 번호가 동시에 와도 한 번만 취소하고 답이 같다")
    void cancelsOnce() {
        fixture.approve("P1", 1000);

        var outcomes = ConcurrentCalls.twice(() -> cancelPayment.execute(cancel("R1", "P1", 300)));

        assertThat(outcomes).allSatisfy(outcome -> {
            assertThat(outcome.error()).isNull();
            assertThat(outcome.value().orElseThrow().getResult()).isEqualTo("CANCELED");
            assertThat(outcome.value().orElseThrow().getCanceledTotal()).isEqualTo(300);
        });
        assertThat(fixture.canceledTotal("P1")).isEqualTo(300);
        assertThat(fixture.count("mock_cancel")).isOne();
    }

    @RepeatedTest(20)
    @DisplayName("F-SIM-12 남은 금액이 한 번 치뿐일 때 같은 환불 번호가 동시에 와도 거절로 바뀌지 않는다")
    void cancelsWholeOnce() {
        fixture.approve("P1", 1000);

        var outcomes = ConcurrentCalls.twice(() -> cancelPayment.execute(cancel("R1", "P1", 1000)));

        assertThat(outcomes)
                .allSatisfy(outcome ->
                        assertThat(outcome.value().orElseThrow().getResult()).isEqualTo("CANCELED"));
        assertThat(fixture.canceledTotal("P1")).isEqualTo(1000);
    }

    @RepeatedTest(20)
    @DisplayName("F-SIM-12 E4 같은 환불 번호가 서로 다른 결제로 동시에 오면 한쪽만 취소하고 다른 쪽 누계는 되돌린다")
    void rollsBackLoser() {
        fixture.approve("P1", 1000);
        fixture.approve("P2", 1000);

        var outcomes = ConcurrentCalls.together(
                () -> cancelPayment.execute(cancel("R1", "P1", 300)),
                () -> cancelPayment.execute(cancel("R1", "P2", 300)));

        assertThat(outcomes.stream().map(ConcurrentCalls.Outcome::error).filter(Objects::nonNull))
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_CANCEL_MISMATCH));
        assertThat(fixture.canceledTotal("P1") + fixture.canceledTotal("P2")).isEqualTo(300);
        assertThat(fixture.canceledTotal((String) fixture.cancel("R1").get("payment_id")))
                .isEqualTo(300);
    }

    @RepeatedTest(20)
    @DisplayName("F-SIM-12 E1 서로 다른 환불이 동시에 와도 취소 누계는 승인액을 넘지 않는다")
    void neverExceedsAmount() {
        fixture.approve("P1", 1000);

        var outcomes = ConcurrentCalls.together(
                () -> cancelPayment.execute(cancel("R1", "P1", 600)),
                () -> cancelPayment.execute(cancel("R2", "P1", 600)));

        assertThat(outcomes)
                .extracting(outcome ->
                        Optional.ofNullable(outcome.value().orElseThrow().getDeclineReason()))
                .containsExactlyInAnyOrder(Optional.empty(), Optional.of("OVER_AMOUNT"));
        assertThat(fixture.canceledTotal("P1")).isEqualTo(600);
    }
}
