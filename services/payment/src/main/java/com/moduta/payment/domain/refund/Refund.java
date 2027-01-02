package com.moduta.payment.domain.refund;

import com.moduta.payment.domain.check.CheckInterval;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItem;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** billing의 환불 요청 한 건. 배분은 접수할 때 정하고, 상태는 저장소의 조건을 건 갱신으로만 바꾼다(ERD 3.3). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Refund {

    /** 결제 시뮬레이터 취소의 멱등 키로도 쓴다. */
    @Id
    private String refundId;

    private String refundReasonId;
    private String paymentId;
    private String paymentItemId;
    private String tenantId;
    private String userId;
    private int amount;
    private int cardCancelAmount;
    private int mileageRestoreAmount;

    @Enumerated(EnumType.STRING)
    private RefundStatus status;

    @Enumerated(EnumType.STRING)
    private @Nullable RefundFailReason failReason;

    @Enumerated(EnumType.STRING)
    private @Nullable DeclineReason declineReason;

    private OffsetDateTime acceptedAt;

    /** 취소를 마지막으로 요청한 시각. 아직 요청하지 않았으면 null */
    private @Nullable OffsetDateTime cancelRequestedAt;

    private @Nullable OffsetDateTime completedAt;
    private int checkCount;

    /** 처리 중일 때만 있다. */
    private @Nullable OffsetDateTime nextCheckAt;

    private Refund(
            String refundId,
            String refundReasonId,
            Payment payment,
            PaymentItem item,
            RefundSplit split,
            OffsetDateTime acceptedAt) {
        this.refundId = refundId;
        this.refundReasonId = refundReasonId;
        this.paymentId = payment.getPaymentId();
        this.paymentItemId = item.getPaymentItemId();
        this.tenantId = payment.getTenantId();
        this.userId = payment.getUserId();
        this.amount = split.cardCancelAmount() + split.mileageRestoreAmount();
        this.cardCancelAmount = split.cardCancelAmount();
        this.mileageRestoreAmount = split.mileageRestoreAmount();
        this.acceptedAt = acceptedAt;
        if (cardCancelAmount > 0) {
            this.status = RefundStatus.PROCESSING;
            this.nextCheckAt = acceptedAt.plus(CheckInterval.SETTLED);
        } else {
            this.status = RefundStatus.COMPLETED;
            this.completedAt = acceptedAt;
        }
    }

    /** 환불을 접수한다. 취소할 카드 금액이 없으면 바로 완료다(F-PAY-06 A1). */
    public static Refund accept(
            String refundId,
            String refundReasonId,
            Payment payment,
            PaymentItem item,
            RefundSplit split,
            OffsetDateTime acceptedAt) {
        return new Refund(refundId, refundReasonId, payment, item, split, acceptedAt);
    }

    public boolean isProcessing() {
        return status == RefundStatus.PROCESSING;
    }

    /** 같은 환불 사유 번호로 다시 온 요청이 처음과 같은 내용인지 */
    public boolean isSameRequest(String requestedPaymentId, String requestedItemId, int requestedAmount) {
        return paymentId.equals(requestedPaymentId)
                && paymentItemId.equals(requestedItemId)
                && amount == requestedAmount;
    }
}
