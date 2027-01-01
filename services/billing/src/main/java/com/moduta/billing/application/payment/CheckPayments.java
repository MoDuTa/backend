package com.moduta.billing.application.payment;

import com.moduta.billing.application.arrears.ApplyArrearsPaymentResult;
import com.moduta.billing.application.arrears.RequestArrearsPayment;
import com.moduta.billing.application.check.CheckRound;
import com.moduta.billing.application.check.CheckRound.Attempt;
import com.moduta.billing.application.pass.ApplyPaymentResult;
import com.moduta.billing.application.pass.RequestOrderPayment;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.CheckPlan;
import com.moduta.billing.domain.arrears.ArrearsPayment;
import com.moduta.billing.domain.arrears.ArrearsPaymentRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.pass.PurchaseOrder;
import com.moduta.billing.domain.pass.PurchaseOrderRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-BIL-21 미결 결제·환불 상태 확인(1·4단계 미결 결제와 S1, E1, E2). 결과를 모르는 구매 주문과 미납 결제 요청의 결제 생성을 같은 번호와 입력으로 다시 부른다.
 *
 * <p>같은 번호로는 결제가 하나만 만들어지고 이미 끝난 결제면 그 결과를 받는다. payment를 부르는 동안에는 트랜잭션을 쥐지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckPayments {

    private final PurchaseOrderRepository orders;
    private final ArrearsPaymentRepository arrearsPayments;
    private final PaymentPort payments;
    private final RequestOrderPayment requestOrderPayment;
    private final RequestArrearsPayment requestArrearsPayment;
    private final ApplyPaymentResult applyPaymentResult;
    private final ApplyArrearsPaymentResult applyArrearsPaymentResult;
    private final CheckRound round;

    public void execute() {
        round.run(startedAt -> takeTurns(
                orders.findDueChecks(startedAt, CheckRound.LIMIT_PER_TENANT).stream()
                        .map(OrderAttempt::new)
                        .toList(),
                arrearsPayments.findDueChecks(startedAt, CheckRound.LIMIT_PER_TENANT).stream()
                        .map(ArrearsAttempt::new)
                        .toList()));
    }

    /** 구매와 납부를 번갈아 놓는다. payment가 답하지 않아 한 회차에 몇 건만 확인해도 한쪽이 밀리지 않는다. */
    private static List<Attempt> takeTurns(List<OrderAttempt> orders, List<ArrearsAttempt> arrears) {
        List<Attempt> mixed = new ArrayList<>(orders.size() + arrears.size());
        for (int index = 0; index < Math.max(orders.size(), arrears.size()); index++) {
            if (index < orders.size()) {
                mixed.add(orders.get(index));
            }
            if (index < arrears.size()) {
                mixed.add(arrears.get(index));
            }
        }
        return mixed;
    }

    /** 결제 번호가 있는 시도는 그 결제의 최종 결과로만 끝난다. 아직 진행 중이거나 답이 없으면 그대로 둔다(E1). */
    private static void applyClosed(
            String sourceId, PaymentPort.Creation creation, Consumer<ApplyPaymentResultCommand> applyResult) {
        if (creation instanceof PaymentPort.Closed closed) {
            applyResult.accept(closed.result());
        } else if (creation instanceof PaymentPort.Rejected) {
            log.error("결제 번호를 받은 시도의 결제 생성을 payment가 거절했습니다. 상태를 유지합니다. 원 업무 {}", sourceId);
        }
    }

    @RequiredArgsConstructor
    private final class OrderAttempt implements Attempt {

        private final PurchaseOrder order;

        @Override
        public OpsCaseTarget target() {
            return OpsCaseTarget.ORDER;
        }

        @Override
        public String id() {
            return order.getOrderId();
        }

        @Override
        public String tenantId() {
            return order.getTenantId();
        }

        @Override
        public CheckPlan plan(OffsetDateTime checkedAt) {
            return order.planCheck(checkedAt);
        }

        @Override
        public boolean goesFirst(OffsetDateTime checkedAt) {
            return order.isAlertDue(checkedAt);
        }

        @Override
        public int startIfUnchanged(CheckPlan plan) {
            return orders.startCheckIfUnchanged(order, plan);
        }

        @Override
        public void check() {
            if (order.isAwaitingPaymentId()) {
                requestOrderPayment.execute(order.getOrderId());
                return;
            }
            applyClosed(
                    order.getOrderId(),
                    payments.createForPass(
                            order.getOrderId(), order.getUserId(), order.getTenantId(), order.getPrice()),
                    applyPaymentResult::execute);
        }

        @Override
        public int markOpsAlertedIfUnchanged(CheckPlan plan, OffsetDateTime alertedAt) {
            return orders.markOpsAlertedIfUnchanged(order.getOrderId(), plan, alertedAt);
        }
    }

    @RequiredArgsConstructor
    private final class ArrearsAttempt implements Attempt {

        private final ArrearsPayment payment;

        @Override
        public OpsCaseTarget target() {
            return OpsCaseTarget.ARREARS_PAYMENT;
        }

        @Override
        public String id() {
            return payment.getRequestId();
        }

        @Override
        public String tenantId() {
            return payment.getTenantId();
        }

        @Override
        public CheckPlan plan(OffsetDateTime checkedAt) {
            return payment.planCheck(checkedAt);
        }

        @Override
        public boolean goesFirst(OffsetDateTime checkedAt) {
            return payment.isAlertDue(checkedAt);
        }

        @Override
        public int startIfUnchanged(CheckPlan plan) {
            return arrearsPayments.startCheckIfUnchanged(payment, plan);
        }

        @Override
        public void check() {
            if (payment.isAwaitingPaymentId()) {
                requestArrearsPayment.execute(payment.getRequestId());
                return;
            }
            List<PaymentPort.ArrearsItem> items = arrearsPayments.findItems(payment.getRequestId()).stream()
                    .map(item -> new PaymentPort.ArrearsItem(item.getArrearsId(), item.getAmount()))
                    .toList();
            applyClosed(
                    payment.getRequestId(),
                    payments.createForArrears(
                            payment.getRequestId(), payment.getUserId(), payment.getTenantId(), items),
                    applyArrearsPaymentResult::execute);
        }

        @Override
        public int markOpsAlertedIfUnchanged(CheckPlan plan, OffsetDateTime alertedAt) {
            return arrearsPayments.markOpsAlertedIfUnchanged(payment.getRequestId(), plan, alertedAt);
        }
    }
}
