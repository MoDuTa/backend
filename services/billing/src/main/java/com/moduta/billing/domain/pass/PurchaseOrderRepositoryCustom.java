package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.CheckPlan;
import java.time.OffsetDateTime;
import java.util.Optional;

/** 주문의 상태는 결제 대기일 때만 바뀐다. 바뀐 행이 1인 쪽만 이어지는 처리를 한다(ERD 3.3). */
public interface PurchaseOrderRepositoryCustom {

    void insert(PurchaseOrder order);

    /**
     * 결제 번호를 받았다. 확인 횟수를 0부터 다시 센다(D-BIL-24). 결제 결과가 먼저 반영됐으면 0
     *
     * @param nextCheckAt 다음에 확인할 시각. 지금 회차가 잡아 둔 시각이 더 늦으면 그대로 둔다. 앞당기면 같은 회차에 다른 pod가 다시 확인한다
     */
    int savePaymentIdIfAwaiting(String orderId, String paymentId, OffsetDateTime nextCheckAt);

    /** 시민에게 확인 중으로 안내한다. 그사이 결제 번호를 받았거나 끝났으면 0 */
    int markDelayGuidedIfAwaiting(String orderId);

    /**
     * payment에 다시 확인하기 전에 이번 확인을 남긴다. 부르다 멈춰도 다음 확인 시각에 이어서 확인한다.
     *
     * @param order 읽은 값. 그 뒤로 다른 쪽이 먼저 집었거나 결제 번호를 받았거나 끝났으면 0
     */
    int startCheckIfUnchanged(PurchaseOrder order, CheckPlan plan);

    /** 확인이 오래 걸린다고 ROOT에 알린 것으로 표시한다. 이미 알렸거나, 끝났거나, 확인하는 사이 결제 번호를 받았으면 0 */
    int markOpsAlertedIfUnchanged(String orderId, CheckPlan plan, OffsetDateTime alertedAt);

    int completeIfPending(String orderId, String paymentId, OffsetDateTime paidAt, OffsetDateTime closedAt);

    /**
     * 결제가 성공하지 못하고 끝나 주문을 취소한다.
     *
     * @param paymentId 끝난 결제의 번호
     */
    int cancelIfPending(String orderId, String paymentId, OffsetDateTime closedAt);

    /**
     * 결제가 만들어지지 않아 주문을 취소한다.
     *
     * @return 취소한 주문을 확인 중으로 안내한 적이 있는지. 취소하지 않았으면 비어 있다. 결제 번호가 있는 주문은 그 결제의 결과로만 끝난다
     */
    Optional<Boolean> cancelRejectedIfAwaiting(String orderId, OffsetDateTime closedAt);
}
