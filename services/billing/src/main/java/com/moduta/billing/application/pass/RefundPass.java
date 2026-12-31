package com.moduta.billing.application.pass;

import com.moduta.billing.application.pass.dto.RefundPassCommand;
import com.moduta.billing.application.pass.dto.RefundPassResult;
import com.moduta.billing.application.pass.mapper.PassRefundResultMapper;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassRefund;
import com.moduta.billing.domain.pass.PassRefundRepository;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.PassUsageRepository;
import com.moduta.billing.domain.pass.RefundBlockReason;
import com.moduta.billing.domain.pass.RefundEstimate;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-04 이용권 환불. 이용권을 환불 중으로 바꾸고 환불 시도를 먼저 저장한 뒤 payment에 환불을 요청한다. 결과는 F-BIL-19가 반영한다.
 *
 * <p>요청 고유값마다 환불 시도는 하나다. 같은 요청이 다시 오면 payment를 부르지 않고 처음 시도의 지금 상태를 답한다. 결과를 모르는 시도는 F-BIL-21이
 * 확인한다(D-BIL-67).
 */
@Service
@RequiredArgsConstructor
public class RefundPass {

    private final MemberRepository members;
    private final WithdrawalLockRepository withdrawalLocks;
    private final PassRepository passes;
    private final PassUsageRepository usages;
    private final PassRefundRepository refunds;
    private final PaymentPort payments;
    private final ApplyPassRefundResult applyPassRefundResult;
    private final PassRefundResultMapper mapper;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    public RefundPassResult execute(RefundPassCommand command) {
        // 신청 기한과 금액은 신청을 받은 시각으로 정한다(D-BIL-09). 회원 행을 기다리는 사이에 기한이 지나도 받는다
        Instant requestedAt = databaseTime.now().truncatedTo(ChronoUnit.MICROS);
        Accepted accepted = transaction.execute(status -> accept(command, requestedAt));
        PassRefund refund = accepted.refund();
        LogContext.businessId(refund.getRefundAttemptId());
        if (accepted.isCreated()) {
            payments.requestRefund(
                            refund.getRefundAttemptId(),
                            refund.getPaymentId(),
                            refund.getPaymentItemId(),
                            refund.getAmount())
                    .ifPresent(applyPassRefundResult::execute);
        }
        return transaction.execute(status -> answer(refund.getRefundAttemptId(), accepted.isCreated()));
    }

    /**
     * 2단계와 3단계 앞부분. 회원 행을 잡아 사용 표시, 대여 확정, 구매, 탈퇴와 차례를 세우고 환불 시도를 저장한다.
     *
     * <p>같은 요청인지를 자격보다 먼저 본다. 환불 중이거나 환불된 이용권이어도 처음 시도의 상태를 답해야 한다(A1).
     */
    private Accepted accept(RefundPassCommand command, Instant requestedAt) {
        String userId = command.getUserId();
        members.insertIfAbsent(userId);
        members.findByIdForUpdate(userId);
        Optional<PassRefund> first = refunds.findByUserIdAndRequestKey(userId, command.getRequestKey());
        if (first.isPresent()) {
            if (!first.get().getPassId().equals(command.getPassId())) {
                throw new BusinessException(BillingErrorCode.BIL_KEY_CONFLICT);
            }
            return new Accepted(first.get(), false);
        }
        Pass pass = passes.findById(command.getPassId())
                .filter(found -> found.getUserId().equals(userId))
                .orElseThrow(() -> new BusinessException(BillingErrorCode.BIL_PASS_NOT_FOUND));
        RefundEstimate estimate = RefundEstimate.of(
                pass,
                !usages.findPassIdsInUse(List.of(pass.getPassId())).isEmpty(),
                withdrawalLocks.isWithdrawingOrWithdrawn(userId),
                requestedAt);
        @Nullable RefundBlockReason blockReason = estimate.blockReason();
        if (blockReason != null) {
            throw new BusinessException(toErrorCode(blockReason));
        }
        if (passes.startRefundIfIssued(pass.getPassId()) == 0) {
            throw new IllegalStateException("회원 행을 잡았는데 이용권의 상태가 바뀌었습니다: " + pass.getPassId());
        }
        PassRefund refund = PassRefund.create(
                numbers.next(), command.getRequestKey(), pass, estimate, requestedAt.atOffset(ZoneOffset.UTC));
        refunds.insert(refund);
        return new Accepted(refund, true);
    }

    /** 4단계. 아직 확인 중이면 그렇게 안내했다고 남긴다. 그 뒤의 거절은 시민이 화면에서 바로 알 수 없어 알려야 한다(D-BIL-47). */
    private RefundPassResult answer(String refundAttemptId, boolean isCreated) {
        refunds.markProcessingGuidedIfChecking(refundAttemptId);
        return mapper.toResult(refunds.findById(refundAttemptId).orElseThrow(), isCreated);
    }

    private static BillingErrorCode toErrorCode(RefundBlockReason reason) {
        return switch (reason) {
            case SUCCESSION_PASS -> BillingErrorCode.BIL_SUCCESSION_PASS_NOT_REFUNDABLE;
            case WITHDRAWAL_IN_PROGRESS -> BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS;
            case IN_USE -> BillingErrorCode.BIL_PASS_IN_USE;
            case NOT_ISSUED, EXPIRED, FREE_PASS, NO_PARTIAL_REFUND, WINDOW_PASSED, ZERO_AMOUNT ->
                BillingErrorCode.BIL_PASS_NOT_REFUNDABLE;
        };
    }

    /** @param isCreated 이번 요청으로 접수했는지 */
    private record Accepted(PassRefund refund, boolean isCreated) {}
}
