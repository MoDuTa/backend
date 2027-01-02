package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.PaymentTestConfig.approval;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.port.ApprovalLookupResult;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.MockCard;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** pod의 시계만 어긋난 때. 결제 화면 유효시간은 DB 시각으로 판정한다(디렉터리 설계 4.7). */
@PaymentTest
class PaymentExpiryDatabaseTimeTest {

    private static final MovableClock DATABASE = MovableClock.at("2026-12-19T10:00:00");

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {
        @Bean
        DatabaseTime databaseTime() {
            return DATABASE::instant;
        }
    }

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    ExpirePayments expirePayments;

    @Autowired
    CheckApprovals checkApprovals;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    MovableClock podClock;

    @Autowired
    PaymentFixture fixture;

    @ParameterizedTest
    @ValueSource(strings = {"PT10M", "PT-10M"})
    @DisplayName("F-PAY-01 E1 pod의 시계가 빠르거나 늦어도 유효 시각과 종료 시각은 DB 시각을 따른다")
    void judgesExpiryByDatabase(Duration podSkew) {
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.APPROVED);
        moveTo(Duration.ZERO, podSkew);
        String paymentId = fixture.addPending(4000);

        moveTo(Duration.ofMinutes(3), podSkew);
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_PAYMENT_EXPIRED));

        moveTo(Duration.ofSeconds(179), podSkew);
        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE));
        assertThat(result.getExpiresAt()).isEqualTo(START.plusMinutes(3));
        assertThat(result.getClosedAt()).isEqualTo(START.plusSeconds(179));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT10M", "PT-10M"})
    @DisplayName("F-PAY-07 1·2단계 pod의 시계가 어긋나도 만료와 거래 없음은 DB 시각으로 판정한다")
    void checksByDatabase(Duration podSkew) {
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.UNKNOWN);
        when(simulator.findApproval(anyString())).thenReturn(ApprovalLookupResult.NOT_FOUND);
        moveTo(Duration.ZERO, podSkew);
        String pending = fixture.addPending("S1", "001", 3000);
        String approving = fixture.addPending("S2", "001", 3000);
        requestPaymentApproval.execute(approval(approving, 0, MockCard.APPROVE));

        moveTo(Duration.ofSeconds(59), podSkew);
        checkApprovals.execute();
        assertThat(fixture.payment(approving)).containsEntry("status", "APPROVING");
        moveTo(Duration.ofSeconds(60), podSkew);
        checkApprovals.execute();
        assertThat(fixture.payment(approving)).containsEntry("status", "FAILED");

        moveTo(Duration.ofSeconds(189), podSkew);
        expirePayments.execute();
        assertThat(fixture.payment(pending)).containsEntry("status", "PENDING");
        moveTo(Duration.ofSeconds(190), podSkew);
        expirePayments.execute();
        assertThat(fixture.payment(pending)).containsEntry("status", "EXPIRED");
    }

    private void moveTo(Duration elapsed, Duration podSkew) {
        DATABASE.moveTo(START.plus(elapsed).toZonedDateTime());
        podClock.moveTo(START.plus(elapsed).plus(podSkew).toZonedDateTime());
    }
}
