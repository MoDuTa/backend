package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.copy.PolicyVersion.PartialRefund;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 지금 환불을 신청하면 돌려받을 금액(R-BIL-04). 이용권에 저장한 구매 당시의 조건으로만 계산한다.
 *
 * @param rule 환불할 수 있을 때만 있다
 * @param amount 환불할 수 있을 때만 있다(원)
 * @param blockReason 환불할 수 없을 때만 있다
 */
public record RefundEstimate(
        @Nullable RefundRule rule,
        @Nullable Integer amount,
        @Nullable RefundBlockReason blockReason) {

    /**
     * 환불할 수 있는지와 금액을 정한다.
     *
     * @param isInUse 해제를 기다리는 사용 표시나 진행 중 대여가 있는지
     * @param now 신청을 받은 시각
     */
    public static RefundEstimate of(Pass pass, boolean isInUse, boolean isWithdrawing, Instant now) {
        @Nullable RefundBlockReason blocked = findCommonBlockReason(pass, isInUse, isWithdrawing, now);
        if (blocked != null) {
            return blocked(blocked);
        }
        boolean isUsed = pass.getValidUseCount() > 0;
        if (!isUsed && isWithinWindow(pass, now)) {
            return new RefundEstimate(RefundRule.FULL, pass.getPrice(), null);
        }
        @Nullable OffsetDateTime expiresAt = pass.getExpiresAt();
        if (expiresAt == null) {
            return blocked(RefundBlockReason.WINDOW_PASSED);
        }
        if (pass.getPartialRefund() != PartialRefund.PRORATED) {
            return blocked(isUsed ? RefundBlockReason.NO_PARTIAL_REFUND : RefundBlockReason.WINDOW_PASSED);
        }
        long remainingDays = Duration.between(now, expiresAt.toInstant()).toDays();
        int amount = Math.toIntExact(pass.getPrice() * remainingDays / pass.getValidDays());
        return amount == 0
                ? blocked(RefundBlockReason.ZERO_AMOUNT)
                : new RefundEstimate(RefundRule.PRORATED, amount, null);
    }

    public boolean isRefundable() {
        return blockReason == null;
    }

    private static @Nullable RefundBlockReason findCommonBlockReason(
            Pass pass, boolean isInUse, boolean isWithdrawing, Instant now) {
        if (pass.getIssueType() == PassIssueType.SUCCESSION) {
            return RefundBlockReason.SUCCESSION_PASS;
        }
        if (pass.getStatus() != PassStatus.ISSUED) {
            return RefundBlockReason.NOT_ISSUED;
        }
        if (pass.isExpired(now)) {
            return RefundBlockReason.EXPIRED;
        }
        if (pass.getPrice() == 0) {
            return RefundBlockReason.FREE_PASS;
        }
        if (isWithdrawing) {
            return RefundBlockReason.WITHDRAWAL_IN_PROGRESS;
        }
        return isInUse ? RefundBlockReason.IN_USE : null;
    }

    /** 결제 성공 시각부터 기한 일수 × 24시간이 되기 직전까지(D-BIL-09) */
    private static boolean isWithinWindow(Pass pass, Instant now) {
        @Nullable OffsetDateTime paidAt = pass.getPaidAt();
        @Nullable Integer windowDays = pass.getRefundWindowDays();
        return paidAt != null
                && windowDays != null
                && now.isBefore(paidAt.toInstant().plus(Duration.ofDays(windowDays)));
    }

    private static RefundEstimate blocked(RefundBlockReason reason) {
        return new RefundEstimate(null, null, reason);
    }
}
