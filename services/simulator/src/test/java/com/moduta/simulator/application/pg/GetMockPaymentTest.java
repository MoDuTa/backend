package com.moduta.simulator.application.pg;

import static com.moduta.simulator.application.pg.PgCommands.cancel;
import static com.moduta.simulator.application.pg.PgTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.pg.PgTestConfig.PgFixture;
import com.moduta.simulator.application.pg.dto.GetMockPaymentResult;
import com.moduta.simulator.domain.pg.MockCard;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(PgTestConfig.class)
class GetMockPaymentTest {

    @Autowired
    GetMockPayment getMockPayment;

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    PgFixture fixture;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("F-SIM-13 승인 확인은 기록한 결과와 취소 누계를 답한다")
    void answersRecordedPayment() {
        clock.moveTo(START.toZonedDateTime());
        fixture.approve("P1", 1000);
        cancelPayment.execute(cancel("R1", "P1", 300));

        GetMockPaymentResult found = getMockPayment.execute("P1").orElseThrow();

        assertThat(found.getPaymentId()).isEqualTo("P1");
        assertThat(found.getResult()).isEqualTo("APPROVED");
        assertThat(found.getAmount()).isEqualTo(1000);
        assertThat(found.getCanceledTotal()).isEqualTo(300);
        assertThat(found.getRequestedAt()).isEqualTo(START);
    }

    @ParameterizedTest
    @EnumSource(
            value = MockCard.class,
            names = {"APPROVE", "DECLINE", "NO_RESPONSE_APPROVE", "NO_RESPONSE_DECLINE"})
    @DisplayName("F-SIM-13 다른 pod의 시계가 조금 늦어도 늦은 승인이 아닌 거래는 바로 보인다")
    void showsOtherCardsEvenIfClockIsBehind(MockCard card) {
        clock.moveTo(START.toZonedDateTime());
        fixture.pay("P1", 1000, card);
        clock.advance(Duration.ofMillis(-100));

        assertThat(getMockPayment.execute("P1").orElseThrow().getAmount()).isEqualTo(1000);
    }

    @Test
    @DisplayName("F-SIM-13 기록이 없는 결제는 거래 없음으로 답한다")
    void answersNotFound() {
        assertNotFound(getMockPayment.execute("P1").orElseThrow());
    }

    @Test
    @DisplayName("F-SIM-13 D-SIM-21 늦은 승인은 5분 전에는 거래 없음, 5분부터 승인으로 답한다")
    void showsLateApprovalAfterDelay() {
        clock.moveTo(START.toZonedDateTime());
        fixture.pay("P1", 1000, MockCard.LATE_APPROVE);
        clock.advance(Duration.ofMinutes(5).minusNanos(1000));
        assertNotFound(getMockPayment.execute("P1").orElseThrow());

        clock.advance(Duration.ofNanos(1000));
        assertThat(getMockPayment.execute("P1").orElseThrow().getResult()).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("F-SIM-13 E1 전체 응답 없음 재현 중에는 승인 확인에도 답하지 않는다")
    void ignoresWhileAllNoResponse() {
        fixture.approve("P1", 1000);
        fixture.turnOn("ALL_NO_RESPONSE");

        assertThat(getMockPayment.execute("P1")).isEmpty();
        assertThat(getMockPayment.execute("NONE")).isEmpty();
    }

    private static void assertNotFound(GetMockPaymentResult found) {
        assertThat(found.getPaymentId()).isEqualTo("P1");
        assertThat(found.getResult()).isEqualTo("NOT_FOUND");
        assertThat(found.getAmount()).isNull();
        assertThat(found.getCanceledTotal()).isNull();
        assertThat(found.getRequestedAt()).isNull();
    }
}
