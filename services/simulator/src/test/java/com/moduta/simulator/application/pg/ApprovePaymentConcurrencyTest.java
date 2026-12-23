package com.moduta.simulator.application.pg;

import static com.moduta.simulator.application.pg.PgCommands.approve;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.pg.PgTestConfig.PgFixture;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.pg.MockCard;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(PgTestConfig.class)
class ApprovePaymentConcurrencyTest {

    @Autowired
    ApprovePayment approvePayment;

    @Autowired
    PgFixture fixture;

    @RepeatedTest(10)
    @DisplayName("F-SIM-12 같은 결제 번호가 동시에 와도 거래는 하나이고 답이 같다")
    void keepsOnePayment() {
        var outcomes = ConcurrentCalls.twice(() -> approvePayment.execute(approve("P1", 1000, MockCard.APPROVE)));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(outcomes)
                .extracting(outcome ->
                        outcome.value().orElseThrow().getRequestedAt().toInstant())
                .containsOnly(outcomes.getFirst()
                        .value()
                        .orElseThrow()
                        .getRequestedAt()
                        .toInstant());
        assertThat(fixture.count("mock_payment")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-SIM-12 E3 같은 결제 번호에 다른 금액이 동시에 오면 한쪽만 기록하고 다른 쪽은 409다")
    void rejectsLaterDifferentAmount() {
        var outcomes = ConcurrentCalls.together(
                () -> approvePayment.execute(approve("P1", 1000, MockCard.APPROVE)),
                () -> approvePayment.execute(approve("P1", 2000, MockCard.APPROVE)));

        assertThat(outcomes.stream().map(ConcurrentCalls.Outcome::error).filter(Objects::nonNull))
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_PAYMENT_MISMATCH));
        assertThat(fixture.count("mock_payment")).isOne();
    }
}
