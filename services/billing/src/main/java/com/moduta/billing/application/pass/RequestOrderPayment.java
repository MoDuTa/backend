package com.moduta.billing.application.pass;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.pass.PurchaseOrder;
import com.moduta.billing.domain.pass.PurchaseOrderRepository;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-02 이용권 구매 및 발급(3단계, E2, E3). 저장해 둔 구매 주문 번호로 payment에 결제 생성을 요청하고 답을 저장한다.
 *
 * <p>같은 주문 번호로는 결제가 하나만 만들어지므로 답을 모르면 몇 번이든 다시 부른다. payment를 부르는 동안에는 트랜잭션을 쥐지 않는다.
 */
@Service
@RequiredArgsConstructor
public class RequestOrderPayment {

    private static final String PASS_PURCHASE = "PASS_PURCHASE";

    /** 결제 번호를 받은 주문의 결과를 F-BIL-21이 처음 확인하기까지의 시간(기능명세서 0.5) */
    private static final Duration FIRST_CHECK_DELAY = Duration.ofMinutes(5);

    private final PurchaseOrderRepository orders;
    private final PaymentPort payments;
    private final ApplyPaymentResult applyPaymentResult;
    private final AlertPort alerts;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /** 결제 생성의 답을 받지 못했다. 응답과 따로 몇 초 안에 다시 요청한다. */
    public record Unconfirmed(String orderId) {}

    /**
     * 결제 번호가 없는 주문이면 결제 생성을 요청한다.
     *
     * @return 더 요청하지 않아도 되는지. 답을 받지 못했으면 false
     */
    public boolean execute(String orderId) {
        LogContext.businessId(orderId);
        PurchaseOrder order = orders.findById(orderId).orElseThrow();
        if (!order.isAwaitingPaymentId()) {
            return true;
        }
        PaymentPort.Creation creation =
                payments.createForPass(orderId, order.getUserId(), order.getTenantId(), order.getPrice());
        transaction.executeWithoutResult(status -> save(order, creation));
        return !(creation instanceof PaymentPort.Unconfirmed);
    }

    /** 답을 기다리는 동안 EV-PAY-01이 먼저 반영됐으면 그 결과를 바꾸지 않는다. */
    private void save(PurchaseOrder order, PaymentPort.Creation creation) {
        switch (creation) {
            case PaymentPort.Created created ->
                orders.savePaymentIdIfAwaiting(
                        order.getOrderId(),
                        created.paymentId(),
                        order.getRequestedAt().plus(FIRST_CHECK_DELAY));
            case PaymentPort.Closed closed -> {
                applyPaymentResult.execute(closed.result());
                // 맞지 않는 결과라 반영하지 않았으면 시민은 확인 중으로 안내받는다. 반영했으면 바뀌는 주문이 없다
                orders.markDelayGuidedIfAwaiting(order.getOrderId());
            }
            case PaymentPort.Rejected rejected -> cancel(order);
            case PaymentPort.Unconfirmed unconfirmed -> orders.markDelayGuidedIfAwaiting(order.getOrderId());
        }
    }

    /** E2. 확인 중으로 안내한 시민은 취소된 것을 화면에서 바로 알 수 없어 알린다. 결제 번호가 없으므로 주문 번호로 구분한다(D-BIL-47). */
    private void cancel(PurchaseOrder order) {
        OffsetDateTime now = now();
        boolean isGuided =
                orders.cancelRejectedIfAwaiting(order.getOrderId(), now).orElse(false);
        if (isGuided) {
            alerts.requestUserAlert(new UserAlert(
                    UserAlertType.BIL_PAYMENT_FAILED,
                    order.getUserId(),
                    order.getTenantId(),
                    order.getOrderId(),
                    order.getOrderId(),
                    now,
                    Map.of("sourceType", PASS_PURCHASE)));
        }
    }

    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
