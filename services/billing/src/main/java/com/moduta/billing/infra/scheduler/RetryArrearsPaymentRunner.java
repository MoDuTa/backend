package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.arrears.RequestArrearsPayment;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** F-BIL-06 E4. 결제 생성의 답을 받지 못한 미납 결제 요청을 응답과 따로 다시 요청한다. */
@Component
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class RetryArrearsPaymentRunner {

    private final PaymentRetries retries;

    @Autowired
    public RetryArrearsPaymentRunner(RequestArrearsPayment requestArrearsPayment) {
        this(requestArrearsPayment, PaymentRetries.createExecutor("arrears-payment-"));
    }

    RetryArrearsPaymentRunner(RequestArrearsPayment requestArrearsPayment, ScheduledExecutorService executor) {
        this.retries = new PaymentRetries(requestArrearsPayment::execute, executor);
    }

    @EventListener
    public void onUnconfirmed(RequestArrearsPayment.Unconfirmed payment) {
        retries.start(payment.requestId());
    }

    @PreDestroy
    void stop() {
        retries.stop();
    }
}
