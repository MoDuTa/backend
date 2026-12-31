package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.CheckPlan;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 이용권 환불 신청 한 번과 그 결과(ERD 3.6). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PassRefund {

    /** 결과를 F-BIL-21이 처음 확인하기까지의 시간(D-BIL-67). 보통은 그 전에 EV-PAY-02·03이 온다 */
    private static final Duration FIRST_CHECK_DELAY = Duration.ofMinutes(1);

    /** 환불 시도 번호. payment에는 환불 사유 번호로 주고, payment의 멱등 키다 */
    @Id
    private String refundAttemptId;

    private String passId;
    private String userId;
    private String tenantId;

    /** 시민이 보낸 요청 고유값. 회원 안에서 하나다 */
    private String requestKey;

    /** 이용권을 산 결제와 그 항목 */
    private String paymentId;

    private String paymentItemId;

    /** 확정 요청액(원). 접수한 뒤에는 바뀌지 않는다 */
    private int amount;

    @Enumerated(EnumType.STRING)
    private RefundRule refundRule;

    @Enumerated(EnumType.STRING)
    private PassRefundStatus status;

    /** 카드 취소액(원). 환불이 끝나야 있다. */
    private @Nullable Integer cardCancelAmount;

    private @Nullable Integer mileageRestoreAmount;

    /** 거절·실패 사유. payment가 준 값이다 */
    private @Nullable String failReason;

    /** 신청을 받은 시각. 신청 기한과 남은 일수의 기준(D-BIL-09) */
    private OffsetDateTime requestedAt;

    /** payment에 같은 요청을 다시 불러 확인한 횟수. 접수할 때의 요청은 세지 않는다 */
    private int checkCount;

    /** 다음에 확인할 시각. 결과가 확정되면 null */
    private @Nullable OffsetDateTime nextCheckAt;

    /** 확인이 오래 걸린다고 ROOT에 알린 시각. 한 번만 알린다 */
    private @Nullable OffsetDateTime opsAlertedAt;

    /** 돈을 내고 산 이용권의 환불을 접수한다. 금액은 신청을 받은 시각으로 계산한 것이다. */
    public static PassRefund create(
            String refundAttemptId, String requestKey, Pass pass, RefundEstimate estimate, OffsetDateTime requestedAt) {
        PassRefund refund = new PassRefund();
        refund.refundAttemptId = refundAttemptId;
        refund.passId = pass.getPassId();
        refund.userId = pass.getUserId();
        refund.tenantId = pass.getTenantId();
        refund.requestKey = requestKey;
        refund.paymentId = Objects.requireNonNull(pass.getPaymentId());
        refund.paymentItemId = Objects.requireNonNull(pass.getPaymentItemId());
        refund.amount = Objects.requireNonNull(estimate.amount());
        refund.refundRule = Objects.requireNonNull(estimate.rule());
        refund.status = PassRefundStatus.CHECKING;
        refund.requestedAt = requestedAt;
        refund.nextCheckAt = requestedAt.plus(FIRST_CHECK_DELAY);
        return refund;
    }

    /** 이번에도 결과를 모르면 그 뒤를 어떻게 할지 */
    public CheckPlan planCheck(OffsetDateTime checkedAt) {
        return CheckPlan.widening(checkCount + 1, requestedAt, checkedAt);
    }

    /** 알릴 때가 됐는데 아직 ROOT에 알리지 않았는지(F-BIL-21 E2) */
    public boolean isAlertDue(OffsetDateTime checkedAt) {
        return opsAlertedAt == null && planCheck(checkedAt).needsAlert();
    }
}
