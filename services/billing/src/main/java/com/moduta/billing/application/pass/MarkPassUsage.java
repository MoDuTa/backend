package com.moduta.billing.application.pass;

import com.moduta.billing.application.pass.dto.MarkPassUsageCommand;
import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.application.pass.mapper.PassUsageResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.member.Member;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.PassUsage;
import com.moduta.billing.domain.pass.PassUsageRepository;
import com.moduta.billing.domain.pass.RentalEligibility;
import com.moduta.billing.domain.pass.RentalRejectReason;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시. 대여 요청 번호마다 한 번만 기록한다. */
@Service
@RequiredArgsConstructor
public class MarkPassUsage {

    private final MemberRepository members;
    private final WithdrawalLockRepository withdrawalLocks;
    private final PassRepository passes;
    private final PassUsageRepository usages;
    private final PassUsageResultMapper mapper;
    private final DatabaseTime databaseTime;

    /**
     * 자격을 다시 확인하고 사용을 표시한다. 자격이 없으면 아무것도 남기지 않아 같은 번호로 다시 오면 그때의 상태로 판정한다.
     *
     * <p>환불 접수, 탈퇴 잠금, 미납 등록도 회원 행을 먼저 잡으므로 판정한 자격이 저장하기 전에 바뀌지 않는다(ERD 3.1).
     */
    @Transactional
    public PassUsageResult execute(MarkPassUsageCommand command) {
        LogContext.businessId(command.getRentRequestId());
        members.insertIfAbsent(command.getUserId());
        Member member = members.findByIdForUpdate(command.getUserId()).orElseThrow();
        Optional<PassUsage> first = usages.findById(command.getRentRequestId());
        if (first.isPresent()) {
            return answerFirst(first.get(), command);
        }
        Instant now = databaseTime.now().truncatedTo(ChronoUnit.MICROS);
        Pass pass = requireUsable(member, command, now);
        PassUsage usage = PassUsage.create(command.getRentRequestId(), pass, now.atOffset(ZoneOffset.UTC));
        if (usages.insertIfAbsent(usage) == 0) {
            // 회원이 다르면 서로 기다리지 않는다. 같은 번호가 다른 회원으로 함께 왔을 때만 여기로 온다
            return answerFirst(usages.findById(command.getRentRequestId()).orElseThrow(), command);
        }
        return mapper.toResult(usage, pass);
    }

    private Pass requireUsable(Member member, MarkPassUsageCommand command, Instant now) {
        @Nullable
        Pass pass = passes.findById(command.getPassId())
                .filter(found -> found.isOwnedBy(command.getUserId(), command.getTenantId()))
                .orElse(null);
        @Nullable
        RentalRejectReason rejectReason = RentalEligibility.findRejectReason(
                member.hasUnpaid(), withdrawalLocks.isWithdrawingOrWithdrawn(command.getUserId()), pass, now);
        if (rejectReason != null || pass == null) {
            throw new BusinessException(
                    rejectReason == null ? BillingErrorCode.BIL_PASS_NOT_USABLE : toErrorCode(rejectReason));
        }
        return pass;
    }

    /** 처음 표시한 결과나 그 뒤에 확정·무효로 끝난 상태를 답한다. */
    private PassUsageResult answerFirst(PassUsage first, MarkPassUsageCommand command) {
        if (!first.hasSameRequest(command.getUserId(), command.getTenantId(), command.getPassId())) {
            throw new BusinessException(BillingErrorCode.BIL_KEY_CONFLICT);
        }
        if (first.isReleased()) {
            throw new BusinessException(BillingErrorCode.BIL_USAGE_RELEASED);
        }
        return mapper.toResult(first, passes.findById(first.getPassId()).orElseThrow());
    }

    private static BillingErrorCode toErrorCode(RentalRejectReason reason) {
        return switch (reason) {
            case ARREARS -> BillingErrorCode.BIL_ARREARS_RESTRICTED;
            case WITHDRAWAL_IN_PROGRESS -> BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS;
            case PASS_NOT_FOUND -> BillingErrorCode.BIL_PASS_NOT_USABLE;
            case PASS_EXPIRED -> BillingErrorCode.BIL_PASS_EXPIRED;
            case PASS_REFUNDING -> BillingErrorCode.BIL_PASS_REFUNDING;
        };
    }
}
