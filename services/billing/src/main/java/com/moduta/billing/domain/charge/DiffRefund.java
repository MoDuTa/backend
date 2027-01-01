package com.moduta.billing.domain.charge;

import com.moduta.billing.domain.CheckPlan;
import com.moduta.billing.domain.arrears.Arrears;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 정정 하나의 차액을 돌려주는 시도 한 번. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DiffRefund {

    /** 첫 시도의 순번. 앞 시도의 실패가 확정된 뒤에만 올린다 */
    static final int FIRST_ATTEMPT = 1;

    /** 환불 사유 번호. {@code 대여 번호:차수:시도 순번}이고 payment의 멱등 키다(D-BIL-49) */
    @Id
    private String refundReasonId;

    private String rentalId;
    private long revision;
    private int attemptSeq;
    private String tenantId;

    /** 미납을 낸 결제와 그 항목 */
    private String paymentId;

    private String paymentItemId;

    /** 돌려줄 차액(원) */
    private int amount;

    @Enumerated(EnumType.STRING)
    private DiffRefundStatus status;

    /** payment에 처음 요청한 시각. 요청한 적이 없으면 null */
    private @Nullable OffsetDateTime requestedAt;

    /** payment에 같은 요청을 다시 불러 확인한 횟수. 첫 요청은 세지 않는다 */
    private int checkCount;

    /** 다음에 요청하거나 확인할 시각. 결과가 확정되면 null */
    private @Nullable OffsetDateTime nextCheckAt;

    /** 확인이 오래 걸린다고 ROOT에 알린 시각. 한 번만 알린다 */
    private @Nullable OffsetDateTime opsAlertedAt;

    /** 확인이 오래 걸린다고 배정된 담당자에게 알린 시각. 한 번만 알린다 */
    private @Nullable OffsetDateTime operatorAlertedAt;

    /** 실패 사유. payment가 준 값이다 */
    private @Nullable String failReason;

    /** 카드 취소가 거절된 사유. payment가 주지 않았으면 null */
    private @Nullable String declineReason;

    /** 이 시도를 연 담당 계정. 첫 시도는 null */
    private @Nullable String restartedBy;

    /** 납부한 미납의 첫 환불 시도를 만든다. 바로 다음 주기에 요청한다. */
    public static DiffRefund create(ChargeCorrection correction, Arrears paid, OffsetDateTime now) {
        DiffRefund refund = new DiffRefund();
        refund.refundReasonId = reasonId(correction.rentalId(), correction.revision(), FIRST_ATTEMPT);
        refund.rentalId = correction.rentalId();
        refund.revision = correction.revision();
        refund.attemptSeq = FIRST_ATTEMPT;
        refund.tenantId = correction.tenantId();
        refund.paymentId = Objects.requireNonNull(paid.getPaymentId());
        refund.paymentItemId = Objects.requireNonNull(paid.getPaymentItemId());
        refund.amount = correction.refundAmount();
        refund.status = DiffRefundStatus.WAITING;
        refund.nextCheckAt = now;
        return refund;
    }

    /** 실패가 확정된 이 시도의 다음 시도를 만든다. 순번만 올리고 금액과 원 결제는 그대로다. 바로 다음 주기에 요청한다. */
    public DiffRefund restart(String operatorId, OffsetDateTime now) {
        if (status != DiffRefundStatus.FAILED) {
            throw new IllegalStateException("실패가 확정되지 않은 차액 환불은 다시 시작하지 않습니다: " + refundReasonId);
        }
        DiffRefund next = new DiffRefund();
        next.attemptSeq = attemptSeq + 1;
        next.refundReasonId = reasonId(rentalId, revision, next.attemptSeq);
        next.rentalId = rentalId;
        next.revision = revision;
        next.tenantId = tenantId;
        next.paymentId = paymentId;
        next.paymentItemId = paymentItemId;
        next.amount = amount;
        next.status = DiffRefundStatus.WAITING;
        next.nextCheckAt = now;
        next.restartedBy = operatorId;
        return next;
    }

    /** 결과를 기다리고 있는지 */
    public boolean isOpen() {
        return status == DiffRefundStatus.WAITING || status == DiffRefundStatus.REQUESTED;
    }

    /** 담당자에게 알릴 수 있는 시도인데 아직 알리지 않았는지(F-BIL-21 E2). 첫 시도는 실패한 적이 없어 확인할 건이 없다. */
    public boolean needsOperatorAlert() {
        return attemptSeq > FIRST_ATTEMPT && operatorAlertedAt == null;
    }

    private static String reasonId(String rentalId, long revision, int attemptSeq) {
        return "%s:%d:%d".formatted(rentalId, revision, attemptSeq);
    }

    /** 지금 요청하면 그 뒤를 어떻게 할지. 첫 요청은 확인으로 세지 않는다. */
    public CheckPlan planCheck(OffsetDateTime checkedAt) {
        return CheckPlan.widening(
                status == DiffRefundStatus.WAITING ? checkCount : checkCount + 1,
                requestedAt == null ? checkedAt : requestedAt,
                checkedAt);
    }

    /** 알릴 때가 됐는데 아직 ROOT에 알리지 않았는지(F-BIL-21 E2) */
    public boolean isAlertDue(OffsetDateTime checkedAt) {
        return opsAlertedAt == null && planCheck(checkedAt).needsAlert();
    }
}
