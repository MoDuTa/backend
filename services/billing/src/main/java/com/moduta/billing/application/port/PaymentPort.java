package com.moduta.billing.application.port;

import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import java.util.List;
import java.util.Optional;

/** 결제를 만들고 환불하는 payment. */
public interface PaymentPort {

    /**
     * 이용권 구매의 결제를 만든다(API-PAY-07). 같은 주문 번호로 다시 부르면 처음 만든 결제의 지금 상태를 받는다.
     *
     * <p>응답이 없거나 계약과 다르면 예외를 던지지 않고 {@link Unconfirmed}를 돌려준다.
     */
    Creation createForPass(String orderId, String userId, String tenantId, int amount);

    /**
     * 미납 납부의 결제를 만든다(API-PAY-07). 다시 부르는 것과 답을 모를 때는 {@link #createForPass}와 같다.
     *
     * @param requestId 미납 결제 요청 번호
     * @param items 담은 미납. 요청할 때 정한 순서대로 준다
     */
    Creation createForArrears(String requestId, String userId, String tenantId, List<ArrearsItem> items);

    /**
     * 결제 항목 하나의 환불을 요청한다(API-PAY-08). 같은 환불 사유 번호로 다시 부르면 처음 접수한 환불의 지금 상태를 받는다.
     *
     * @return 확정된 결과. 처리 중이거나 응답이 없거나 계약과 다르면 비어 있다
     */
    Optional<ApplyRefundResultCommand> requestRefund(
            String refundReasonId, String paymentId, String paymentItemId, int amount);

    /** 미납 하나와 낼 금액(원) */
    record ArrearsItem(String arrearsId, int amount) {}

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
