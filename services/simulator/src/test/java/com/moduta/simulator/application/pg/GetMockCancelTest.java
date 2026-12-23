package com.moduta.simulator.application.pg;

import static com.moduta.simulator.application.pg.PgCommands.cancel;
import static com.moduta.simulator.application.pg.PgTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.pg.PgTestConfig.PgFixture;
import com.moduta.simulator.application.pg.dto.GetMockCancelResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(PgTestConfig.class)
class GetMockCancelTest {

    @Autowired
    GetMockCancel getMockCancel;

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    PgFixture fixture;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("F-SIM-13 취소 확인은 기록한 결과를 답한다")
    void answersRecordedCancel() {
        clock.moveTo(START.toZonedDateTime());
        fixture.approve("P1", 1000);
        cancelPayment.execute(cancel("R1", "P1", 300));

        GetMockCancelResult found = getMockCancel.execute("R1").orElseThrow();

        assertThat(found.getRefundId()).isEqualTo("R1");
        assertThat(found.getResult()).isEqualTo("CANCELED");
        assertThat(found.getPaymentId()).isEqualTo("P1");
        assertThat(found.getCancelAmount()).isEqualTo(300);
        assertThat(found.getDeclineReason()).isNull();
        assertThat(found.getProcessedAt()).isEqualTo(START);
    }

    @Test
    @DisplayName("F-SIM-13 기록이 없는 환불은 취소 기록 없음으로 답한다")
    void answersNotFound() {
        GetMockCancelResult found = getMockCancel.execute("R1").orElseThrow();

        assertThat(found.getRefundId()).isEqualTo("R1");
        assertThat(found.getResult()).isEqualTo("NOT_FOUND");
        assertThat(found.getPaymentId()).isNull();
        assertThat(found.getCancelAmount()).isNull();
        assertThat(found.getProcessedAt()).isNull();
    }

    @Test
    @DisplayName("F-SIM-13 E1 전체 응답 없음 재현 중에는 취소 확인에도 답하지 않는다")
    void ignoresWhileAllNoResponse() {
        fixture.turnOn("ALL_NO_RESPONSE");

        assertThat(getMockCancel.execute("R1")).isEmpty();
    }
}
