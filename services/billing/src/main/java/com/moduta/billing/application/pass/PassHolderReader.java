package com.moduta.billing.application.pass;

import com.moduta.billing.domain.member.Member;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.pass.PassHolderState;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.PurchaseOrderRepository;
import java.time.Instant;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 한 지자체의 이용권을 사거나 쓸 수 있는지 가리는 회원 쪽 상태를 읽는다. */
@Component
@RequiredArgsConstructor
class PassHolderReader {

    private final MemberRepository members;
    private final WithdrawalLockRepository withdrawalLocks;
    private final PassRepository passes;
    private final PurchaseOrderRepository orders;

    /** 이 값으로 무언가를 바꾸려면 회원 행을 먼저 잡는다. */
    PassHolderState read(String userId, String tenantId, Instant now) {
        return new PassHolderState(
                withdrawalLocks.isWithdrawingOrWithdrawn(userId),
                members.findById(userId).filter(Member::hasUnpaid).isPresent(),
                passes.findForRental(userId, tenantId, now.atOffset(ZoneOffset.UTC))
                        .orElse(null),
                orders.findPendingOrderId(userId, tenantId).orElse(null));
    }
}
