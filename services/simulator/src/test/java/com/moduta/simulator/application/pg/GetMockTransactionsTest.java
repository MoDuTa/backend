package com.moduta.simulator.application.pg;

import static com.moduta.simulator.application.pg.PgCommands.cancel;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.pg.PgTestConfig.PgFixture;
import com.moduta.simulator.application.pg.dto.GetMockTransactionsResult;
import com.moduta.simulator.application.pg.dto.MockCancelRecordResult;
import com.moduta.simulator.application.pg.dto.MockPaymentRecordResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.pg.MockCard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(PgTestConfig.class)
class GetMockTransactionsTest {

    @Autowired
    GetMockTransactions getMockTransactions;

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    PgFixture fixture;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("F-SIM-05 1단계 2단계 결제 번호로 승인과 그 결제의 취소를 모두 답한다. 아직 조회되지 않는 늦은 승인도 저장된 대로 보인다")
    void findsByPayment() {
        clock.moveTo(PgTestConfig.START.toZonedDateTime());
        fixture.pay("P1", 1000, MockCard.LATE_APPROVE);
        cancelPayment.execute(cancel("R1", "P1", 300));
        cancelPayment.execute(cancel("R2", "P1", 900));

        GetMockTransactionsResult result = getMockTransactions.execute("P1", null);

        assertThat(result.getPayment()).isNotNull().satisfies(payment -> {
            assertThat(payment.getMockCard()).isEqualTo("LATE_APPROVE");
            assertThat(payment.getRequestedAt()).isEqualTo(PgTestConfig.START);
            assertThat(payment.getVisibleAt()).isAfter(payment.getRequestedAt());
        });
        assertThat(result.getCancels())
                .extracting(MockCancelRecordResult::getRefundId)
                .containsExactly("R1", "R2");
    }

    @Test
    @DisplayName("F-SIM-05 1단계 2단계 환불 번호로 그 취소와 원 결제만 답한다")
    void findsByRefund() {
        fixture.approve("P1", 1000);
        cancelPayment.execute(cancel("R1", "P1", 300));
        cancelPayment.execute(cancel("R2", "P1", 200));

        GetMockTransactionsResult result = getMockTransactions.execute(null, "R1");

        assertThat(result.getPayment())
                .isNotNull()
                .extracting(MockPaymentRecordResult::getCanceledTotal)
                .isEqualTo(500);
        assertThat(result.getCancels())
                .extracting(MockCancelRecordResult::getRefundId)
                .containsExactly("R1");
    }

    @Test
    @DisplayName("API-SIM-10 기록이 없으면 빈 결과를, 원 결제가 없는 취소면 취소만 답한다")
    void answersMissingRecords() {
        cancelPayment.execute(cancel("R1", "NONE", 300));

        assertThat(getMockTransactions.execute("P9", null).getPayment()).isNull();
        assertThat(getMockTransactions.execute("P9", null).getCancels()).isEmpty();
        assertThat(getMockTransactions.execute(null, "R9").getCancels()).isEmpty();
        assertThat(getMockTransactions.execute(null, "R1").getPayment()).isNull();
        assertThat(getMockTransactions.execute(null, "R1").getCancels()).hasSize(1);
    }

    @Test
    @DisplayName("API-SIM-10 결제 번호와 환불 번호 가운데 하나만 받는다")
    void requiresOneCondition() {
        for (String[] ids : new String[][] {{null, null}, {"P1", "R1"}}) {
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> getMockTransactions.execute(ids[0], ids[1]))
                    .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_INVALID_REQUEST));
        }
    }
}
