package com.moduta.billing.domain.charge;

import com.moduta.billing.domain.CheckPlan;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 시도의 상태는 앞 상태를 조건으로 걸어 바꾼다(ERD 3.15). */
public interface DiffRefundRepositoryCustom {

    /** 정정 하나에 진행 중인 시도는 하나다(유일 제약). */
    void insert(DiffRefund refund);

    /**
     * payment를 부르기 전에 부른다고 남기고 다음 확인 시각을 정한다. 부르다 멈춰도 그때 이어서 확인한다.
     *
     * @param refund 읽은 시도. 그 뒤로 다른 쪽이 먼저 집었거나 결과가 확정됐으면 0
     */
    int requestIfUnchanged(DiffRefund refund, OffsetDateTime requestedAt, CheckPlan plan);

    /** 완료로 끝낸다. 실패로 끝낸 시도가 늦게 완료된 것도 바꾼다. 이미 완료했으면 0 */
    int completeIfNotCompleted(String refundReasonId, Completion completion);

    /** 실패로 끝낸다. 이미 결과가 확정됐으면 0 */
    int failIfOpen(String refundReasonId, Failure failure);

    /** 확인이 오래 걸린다고 ROOT에 알린 것으로 표시한다. 이미 알렸거나, 결과가 확정됐거나, 다른 쪽이 다시 집었으면 0 */
    int markOpsAlertedIfUnchanged(String refundReasonId, CheckPlan plan, OffsetDateTime alertedAt);

    /** 확인이 오래 걸린다고 담당자에게 알린 것으로 표시한다. 이미 알렸거나 결과가 확정됐으면 0 */
    int markOperatorAlertedIfOpen(String refundReasonId, OffsetDateTime alertedAt);

    /** 완료된 환불. 카드 취소액과 마일리지 복구액의 합이 환불 금액이다. */
    record Completion(
            String paymentRefundId, int cardCancelAmount, int mileageRestoreAmount, OffsetDateTime completedAt) {}

    /**
     * 실패한 환불.
     *
     * @param paymentRefundId payment가 환불을 만들지 않고 거절했으면 null
     * @param declineReason 카드 취소가 거절된 사유. payment가 주지 않았으면 null
     */
    record Failure(
            @Nullable String paymentRefundId,
            String failReason,
            @Nullable String declineReason,
            OffsetDateTime closedAt) {}
}
