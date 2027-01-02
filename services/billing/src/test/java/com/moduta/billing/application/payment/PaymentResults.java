package com.moduta.billing.application.payment;

import static com.moduta.billing.BillingTestConfig.START;

import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand.Item;
import java.util.List;

/** payment가 준 최종 결과. 결제 번호는 {@code PAY-원 업무 번호}이고 지자체는 001이다. */
final class PaymentResults {

    private PaymentResults() {}

    /** 3만 원짜리 이용권 구매 */
    static ApplyPaymentResultCommand order(String orderId, String userId, String status) {
        return result(orderId, userId, status, new Item("ITEM-" + orderId, "PASS", orderId, 30_000));
    }

    /** 3,000원짜리 미납 {@code A-요청 번호} 하나의 납부 */
    static ApplyPaymentResultCommand arrears(String requestId, String userId, String status) {
        return result(requestId, userId, status, new Item("ITEM-" + requestId, "ARREARS", "A-" + requestId, 3_000));
    }

    private static ApplyPaymentResultCommand result(String sourceId, String userId, String status, Item item) {
        return ApplyPaymentResultCommand.of("PAY-" + sourceId, sourceId, userId, "001", status, START, List.of(item));
    }
}
