package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.pass.RequestOrderPayment;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** F-BIL-02 E3. 결제 생성의 답을 받지 못한 주문을 응답과 따로 다시 요청한다. */
@Component
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class RetryOrderPaymentRunner {

    private final PaymentRetries retries;

    @Autowired
    public RetryOrderPaymentRunner(RequestOrderPayment requestOrderPayment) {
        this(requestOrderPayment, PaymentRetries.createExecutor("order-payment-"));
    }

    RetryOrderPaymentRunner(RequestOrderPayment requestOrderPayment, ScheduledExecutorService executor) {
        this.retries = new PaymentRetries(requestOrderPayment::execute, executor);
    }

    @EventListener
    public void onUnconfirmed(RequestOrderPayment.Unconfirmed order) {
        retries.start(order.orderId());
    }

    @PreDestroy
    void stop() {
        retries.stop();
    }
}
