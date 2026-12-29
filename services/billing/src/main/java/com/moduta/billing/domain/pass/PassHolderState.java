package com.moduta.billing.domain.pass;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 한 지자체의 이용권을 사거나 쓸 수 있는지 가리는 회원 쪽 상태.
 *
 * @param hasUnpaid 전국 미납이 있는지
 * @param pass 그 지자체의 만료 전 발급, 환불 중, 만료 이용권 가운데 하나. 없으면 null
 * @param pendingOrderId 그 지자체의 결제 대기 주문
 */
public record PassHolderState(
        boolean isWithdrawing,
        boolean hasUnpaid,
        @Nullable Pass pass,
        @Nullable String pendingOrderId) {

    /** 구매할 수 없는 사유를 F-BIL-02가 거절하는 순서로 모두 모은다. */
    public List<BlockReason> findPurchaseBlockReasons(Instant now) {
        List<BlockReason> reasons = findCommonBlockReasons();
        if (pass != null && pass.isHeld(now)) {
            reasons.add(pass.getStatus() == PassStatus.REFUNDING ? BlockReason.PASS_REFUNDING : BlockReason.PASS_OWNED);
        }
        if (pendingOrderId != null) {
            reasons.add(BlockReason.ORDER_PENDING);
        }
        return reasons;
    }

    /** 가진 이용권으로 대여할 수 없는 사유 */
    public List<BlockReason> findRideBlockReasons(Instant now) {
        List<BlockReason> reasons = findCommonBlockReasons();
        @Nullable
        RentalRejectReason rejected = pass == null ? RentalRejectReason.PASS_NOT_FOUND : pass.findRejectReason(now);
        if (rejected != null) {
            reasons.add(BlockReason.valueOf(rejected.name()));
        }
        return reasons;
    }

    private List<BlockReason> findCommonBlockReasons() {
        List<BlockReason> reasons = new ArrayList<>();
        if (isWithdrawing) {
            reasons.add(BlockReason.WITHDRAWAL_IN_PROGRESS);
        }
        if (hasUnpaid) {
            reasons.add(BlockReason.ARREARS);
        }
        return reasons;
    }
}
