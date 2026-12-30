package com.moduta.payment.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.log.LogContext;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.application.refund.RefundPayment;
import com.moduta.payment.application.refund.RequestRefundCancel;
import com.moduta.payment.application.refund.dto.RefundPaymentCommand;
import com.moduta.payment.application.refund.dto.RefundPaymentResult;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionTemplate;

/** 시험에서는 주기 작업을 끄므로 바로 보내는 일만 따로 켠다. */
@PaymentTest
class RefundCancelWorkerTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Worker {
        @Bean
        RefundCancelWorker refundCancelWorker(RequestRefundCancel requestRefundCancel) {
            return new RefundCancelWorker(requestRefundCancel);
        }
    }

    @Autowired
    RefundPayment refundPayment;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    PaymentFixture fixture;

    @Test
    @DisplayName("D-PAY-14 결제 시뮬레이터를 기다리지 않고 답하고, 접수를 저장한 뒤 다른 스레드가 취소를 요청한다")
    void cancelsAfterAnswer() {
        CountDownLatch answered = new CountDownLatch(1);
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenAnswer(call -> {
            assertThat(answered.await(10, TimeUnit.SECONDS)).isTrue();
            return CardCancelResult.CANCELED;
        });

        RefundPaymentResult result = refundPayment.execute(command());
        answered.countDown();

        assertThat(result.getRefund().getStatus()).isEqualTo("PROCESSING");
        verify(simulator, timeout(10_000))
                .requestCancel(
                        result.getRefund().getRefundId(), result.getRefund().getPaymentId(), 1000);
        waitUntilCompleted(result.getRefund().getRefundId());
    }

    @Test
    @DisplayName("API 명세서 3장 다른 스레드가 보내는 취소 요청에도 billing이 보낸 요청 번호를 잇는다")
    void keepsRequestId() {
        AtomicReference<@Nullable String> sent = new AtomicReference<>();
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenAnswer(call -> {
            sent.set(LogContext.requestId());
            return CardCancelResult.CANCELED;
        });

        RefundPaymentCommand command = command();
        LogContext.put(LogContext.REQUEST_ID, "REQUEST-1");
        try {
            waitUntilCompleted(refundPayment.execute(command).getRefund().getRefundId());
        } finally {
            LogContext.clear();
        }

        assertThat(sent.get()).isEqualTo("REQUEST-1");
    }

    @Test
    @DisplayName("D-PAY-14 접수가 저장되지 않았으면 취소를 요청하지 않는다")
    void doesNotCancelRolledBack() {
        RefundPaymentCommand command = command();

        transaction.executeWithoutResult(status -> {
            refundPayment.execute(command);
            status.setRollbackOnly();
        });

        verify(simulator, after(300).never()).requestCancel(anyString(), anyString(), anyInt());
        verify(simulator, never()).findCancel(anyString());
        assertThat(fixture.count("refund")).isZero();
    }

    private RefundPaymentCommand command() {
        String paymentId = fixture.addSucceeded("S1", 0, 3000);
        return RefundPaymentCommand.builder()
                .refundReasonId("R1")
                .paymentId(paymentId)
                .paymentItemId(fixture.itemId(paymentId))
                .amount(1000)
                .build();
    }

    /** 다음 시험이 DB를 비우기 전에 결과 저장까지 끝나야 한다. */
    private void waitUntilCompleted(String refundId) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!"COMPLETED".equals(fixture.refund(refundId).get("status"))) {
            assertThat(System.nanoTime()).as("10초 안에 완료").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }
}
