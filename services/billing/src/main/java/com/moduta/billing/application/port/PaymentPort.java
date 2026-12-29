package com.moduta.billing.application.port;

import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;

/** 결제를 만들고 결과를 알려 주는 payment. */
public interface PaymentPort {

    /**
     * 이용권 구매의 결제를 만든다(API-PAY-07). 같은 주문 번호로 다시 부르면 처음 만든 결제의 지금 상태를 받는다.
     *
     * <p>응답이 없거나 계약과 다르면 예외를 던지지 않고 {@link Unconfirmed}를 돌려준다.
     */
    Creation createForPass(String orderId, String userId, String tenantId, int amount);

    /** 결제 생성을 요청한 결과 */
    sealed interface Creation permits Created, Closed, Rejected, Unconfirmed {}

    /** 결제가 있고 아직 끝나지 않았다. */
    record Created(String paymentId) implements Creation {}

    /** 앞서 만든 결제가 이미 끝났다. */
    record Closed(ApplyPaymentResultCommand result) implements Creation {}

    /** 결제를 만들지 않는다고 명시적으로 거절했다. */
    record Rejected() implements Creation {}

    /** 만들었는지 알 수 없다. */
    record Unconfirmed() implements Creation {}
}
