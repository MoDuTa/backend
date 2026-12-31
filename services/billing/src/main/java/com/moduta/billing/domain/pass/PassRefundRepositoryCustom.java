package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.CheckPlan;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** 환불의 상태는 앞 상태를 조건으로 걸어 바꾼다(ERD 3.6). */
public interface PassRefundRepositoryCustom {

    /** 이용권 하나에 확인 중인 환불은 하나다(유일 제약). 회원 행을 먼저 잡는다. */
    void insert(PassRefund refund);

    /** 시민에게 확인 중으로 답한다고 남긴다. 이미 결과가 확정됐으면 0 */
    int markProcessingGuidedIfChecking(String refundAttemptId);

    /**
     * payment를 부르기 전에 확인한다고 남기고 다음 확인 시각을 정한다. 신청의 응답에서 결과를 답하지 못한 것이라 확인 중으로 안내한 것으로 본다(D-BIL-67).
     *
     * @param refund 읽은 환불. 그 뒤로 다른 쪽이 먼저 집었거나 결과가 확정됐으면 0
     */
    int startCheckIfUnchanged(PassRefund refund, CheckPlan plan);

    /** 완료로 끝낸다. 이미 결과가 확정됐으면 0 */
    int completeIfChecking(String refundAttemptId, Completion completion);

    /**
     * 거절로 끝낸다.
     *
     * @return 시민에게 확인 중으로 안내한 환불인지. 이미 결과가 확정됐으면 비어 있다
     */
    Optional<Boolean> rejectIfChecking(String refundAttemptId, Rejection rejection);

    /** 확인이 오래 걸린다고 ROOT에 알린 것으로 표시한다. 이미 알렸거나, 결과가 확정됐거나, 다른 쪽이 다시 집었으면 0 */
    int markOpsAlertedIfUnchanged(String refundAttemptId, CheckPlan plan, OffsetDateTime alertedAt);

    /** 완료된 환불. 카드 취소액과 마일리지 복구액의 합이 환불 금액이다. */
    record Completion(
            String paymentRefundId, int cardCancelAmount, int mileageRestoreAmount, OffsetDateTime completedAt) {}

    /**
     * 거절되거나 실패한 환불.
     *
     * @param paymentRefundId payment가 환불을 만들지 않고 거절했으면 null
     */
    record Rejection(@Nullable String paymentRefundId, String failReason, OffsetDateTime closedAt) {}
}
