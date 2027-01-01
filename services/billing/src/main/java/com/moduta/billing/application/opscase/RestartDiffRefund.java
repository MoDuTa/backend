package com.moduta.billing.application.opscase;

import com.moduta.billing.application.opscase.dto.RestartDiffRefundCommand;
import com.moduta.billing.application.opscase.dto.RestartDiffRefundResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.charge.ChargeCorrectionRepository;
import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.charge.DiffRefundStatus;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.opscase.BillingOperator;
import com.moduta.billing.domain.opscase.ManualCheckCase;
import com.moduta.billing.domain.opscase.ManualCheckCaseRepository;
import com.moduta.billing.domain.opscase.ManualCheckCaseRepository.CheckRecord;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-21 미결 결제·환불 상태 확인(3단계, API-BIL-19). 실패가 확정된 차액 환불을 다음 순번의 새 시도로 다시 시작한다.
 *
 * <p>시도를 저장만 하고 payment는 부르지 않는다. 요청은 1분 주기 확인({@code CheckDiffRefunds})이 한다.
 */
@Service
@RequiredArgsConstructor
public class RestartDiffRefund {

    private final OperatorAccess access;
    private final ManualCheckCaseRepository cases;
    private final MemberRepository members;
    private final DiffRefundRepository diffRefunds;
    private final ChargeCorrectionRepository corrections;
    private final DatabaseTime databaseTime;

    /**
     * 앞 시도의 실패가 확정됐을 때만 연다. 결과를 모르는 동안 새 번호로 요청하면 같은 차액을 두 번 돌려줄 수 있다.
     *
     * <p>회원, 담당 계정, 건 순서로 잡는다. 환불 결과 반영도 회원부터 잡으므로 늦게 온 완료와 겹쳐도 한쪽이 먼저 끝난다.
     */
    @Transactional
    public RestartDiffRefundResult execute(RestartDiffRefundCommand command) {
        LogContext.businessId(command.getCaseId());
        cases.find(command.getCaseId())
                .filter(found -> found.type() == OpsCaseType.DIFF_REFUND_FAILED)
                .flatMap(found -> diffRefunds.findUserId(found.targetId()))
                .ifPresent(members::findByIdForUpdate);
        BillingOperator operator = access.requireForChange(command.getOperatorId(), command.getLoginVersion());
        ManualCheckCase opsCase = OperatorAccess.requireAssigned(cases.findForUpdate(command.getCaseId()), operator);
        if (opsCase.type() != OpsCaseType.DIFF_REFUND_FAILED) {
            throw new BusinessException(BillingErrorCode.BIL_CASE_TYPE_MISMATCH);
        }
        if (opsCase.isClosed()) {
            throw new BusinessException(BillingErrorCode.BIL_CASE_CLOSED);
        }
        DiffRefund current = diffRefunds
                .findById(opsCase.targetId())
                .flatMap(first -> diffRefunds.findCurrent(first.getRentalId(), first.getRevision()))
                .orElseThrow();
        if (current.getAttemptSeq() == command.getExpectedAttemptSeq() + 1 && current.isOpen()) {
            return toResult(opsCase, current, false);
        }
        if (current.getAttemptSeq() != command.getExpectedAttemptSeq()) {
            throw new BusinessException(BillingErrorCode.BIL_ATTEMPT_SEQ_CONFLICT);
        }
        if (current.getStatus() != DiffRefundStatus.FAILED) {
            throw new BusinessException(BillingErrorCode.BIL_DIFF_REFUND_NOT_FAILED);
        }
        return toResult(opsCase, restart(opsCase, current, command), true);
    }

    private DiffRefund restart(ManualCheckCase opsCase, DiffRefund failed, RestartDiffRefundCommand command) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        if (corrections.restartIfManual(failed) == 0) {
            throw new IllegalStateException("실패한 차액 환불의 정정이 수동 확인 상태가 아닙니다: " + failed.getRefundReasonId());
        }
        DiffRefund next = failed.restart(command.getOperatorId(), now);
        diffRefunds.insert(next);
        cases.recordRestart(
                opsCase.caseId(),
                command.getOperatorId(),
                new CheckRecord(command.getCheckResult(), command.getReason()),
                now);
        return next;
    }

    private static RestartDiffRefundResult toResult(ManualCheckCase opsCase, DiffRefund refund, boolean isCreated) {
        return RestartDiffRefundResult.builder()
                .isCreated(isCreated)
                .caseId(opsCase.caseId())
                .refundReasonId(refund.getRefundReasonId())
                .attemptSeq(refund.getAttemptSeq())
                .amount(refund.getAmount())
                .status(refund.getStatus().name())
                .build();
    }
}
