package com.moduta.billing.domain.pass;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** 대여 자격의 판정 순서(D-BIL-59). 미납, 탈퇴 처리 중, 이용권 순서로 처음 걸린 사유 하나만 답한다. */
public final class RentalEligibility {

    private RentalEligibility() {}

    /**
     * 자격을 판정한다.
     *
     * @param hasUnpaid 전국 미납이 있는지
     * @param pass 쓰려는 이용권. 그 회원·지자체의 것이 없으면 null
     * @return 대여할 수 없는 사유. 자격이 있으면 null
     */
    public static @Nullable RentalRejectReason findRejectReason(
            boolean hasUnpaid, boolean isWithdrawing, @Nullable Pass pass, Instant now) {
        if (hasUnpaid) {
            return RentalRejectReason.ARREARS;
        }
        if (isWithdrawing) {
            return RentalRejectReason.WITHDRAWAL_IN_PROGRESS;
        }
        return pass == null ? RentalRejectReason.PASS_NOT_FOUND : pass.findRejectReason(now);
    }
}
