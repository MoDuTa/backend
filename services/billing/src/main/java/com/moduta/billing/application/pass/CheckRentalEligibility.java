package com.moduta.billing.application.pass;

import com.moduta.billing.application.pass.dto.RentalEligibilityResult;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.member.Member;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.RentalEligibility;
import com.moduta.billing.domain.pass.RentalRejectReason;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-10 대여 자격 사전 확인. 지자체 운영 상태는 rental이 자기 사본으로 본다. */
@Service
@RequiredArgsConstructor
public class CheckRentalEligibility {

    private final MemberRepository members;
    private final WithdrawalLockRepository withdrawalLocks;
    private final PassRepository passes;
    private final ArrearsRepository arrears;
    private final DatabaseTime databaseTime;

    /** 판정과 미납 합계를 같은 시점의 값으로 읽는다. 그사이 납부돼 미납인데 합계가 0원인 답이 나오지 않는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RentalEligibilityResult execute(String userId, String tenantId) {
        Instant now = databaseTime.now();
        @Nullable
        Pass pass = passes.findForRental(userId, tenantId, now.atOffset(ZoneOffset.UTC))
                .orElse(null);
        @Nullable
        RentalRejectReason rejectReason = RentalEligibility.findRejectReason(
                members.findById(userId).filter(Member::hasUnpaid).isPresent(),
                withdrawalLocks.isWithdrawingOrWithdrawn(userId),
                pass,
                now);
        if (rejectReason != null || pass == null) {
            return reject(userId, rejectReason == null ? RentalRejectReason.PASS_NOT_FOUND : rejectReason);
        }
        return RentalEligibilityResult.builder()
                .isEligible(true)
                .passId(pass.getPassId())
                .rideMinutes(pass.getRideMinutes())
                .displayStatus(pass.getExpiresAt() == null ? "UNUSED" : "VALID")
                .expiresAt(pass.getExpiresAt())
                .build();
    }

    private RentalEligibilityResult reject(String userId, RentalRejectReason reason) {
        return RentalEligibilityResult.builder()
                .isEligible(false)
                .rejectReason(reason.name())
                .unpaidTotal(reason == RentalRejectReason.ARREARS ? arrears.sumUnpaidAmount(userId) : null)
                .build();
    }
}
