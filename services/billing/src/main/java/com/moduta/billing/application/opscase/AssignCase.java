package com.moduta.billing.application.opscase;

import com.moduta.billing.application.opscase.dto.AssignCaseCommand;
import com.moduta.billing.application.opscase.dto.AssignCaseResult;
import com.moduta.billing.application.opscase.mapper.CaseResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.opscase.BillingOperator;
import com.moduta.billing.domain.opscase.BillingOperatorRepository;
import com.moduta.billing.domain.opscase.ManualCheckCase;
import com.moduta.billing.domain.opscase.ManualCheckCase.Assignment;
import com.moduta.billing.domain.opscase.ManualCheckCaseRepository;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-21 미결 결제·환불 상태 확인(수동 확인 배정, API-BIL-15). 중앙 MASTER가 건 하나를 사용 중인 담당 계정 하나에 배정한다(D-BIL-42). */
@Service
@RequiredArgsConstructor
public class AssignCase {

    private final BillingOperatorRepository operators;
    private final ManualCheckCaseRepository cases;
    private final OperatorAlertRequester alerts;
    private final CaseResultMapper mapper;
    private final DatabaseTime databaseTime;

    /**
     * 읽은 배정 변경 순서가 그대로일 때만 배정하고 새 담당자에게만 알린다. 같은 요청이 다시 오면 이미 반영한 배정을 돌려준다.
     *
     * <p>지금 담당자를 다시 지정하기 직전에 차액 환불이 또 실패해 시스템이 순서를 올렸을 때도 같다. 그 담당자에게 이미 다시 알렸다(D-BIL-68).
     *
     * <p>담당 계정을 먼저 잡아 중지와 차례를 세운다. 중지가 먼저면 여기서 거절하고, 배정이 먼저면 중지가 이 배정까지 푼다.
     */
    @Transactional
    public AssignCaseResult execute(AssignCaseCommand command) {
        LogContext.businessId(command.getCaseId());
        Optional<BillingOperator> operator = operators.findForShare(command.getAssigneeId());
        ManualCheckCase opsCase = cases.findForUpdate(command.getCaseId())
                .orElseThrow(() -> new BusinessException(BillingErrorCode.BIL_CASE_NOT_FOUND));
        @Nullable Assignment current = opsCase.assignment();
        if (current != null
                && current.assigneeId().equals(command.getAssigneeId())
                && opsCase.assignSeq() == command.getExpectedAssignSeq() + 1) {
            return mapper.toAssignResult(opsCase.caseId(), opsCase.assignSeq(), current);
        }
        if (opsCase.isClosed()) {
            throw new BusinessException(BillingErrorCode.BIL_CASE_CLOSED);
        }
        if (opsCase.assignSeq() != command.getExpectedAssignSeq()) {
            throw new BusinessException(BillingErrorCode.BIL_ASSIGN_SEQ_CONFLICT);
        }
        return assign(
                opsCase,
                operator.filter(BillingOperator::canHandle)
                        .orElseThrow(() -> new BusinessException(BillingErrorCode.BIL_OPERATOR_NOT_ACTIVE)),
                command.getMasterId());
    }

    private AssignCaseResult assign(ManualCheckCase opsCase, BillingOperator operator, String masterId) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        if (cases.assignIfUnchanged(opsCase, operator, masterId, now) == 0) {
            throw new IllegalStateException("잡아 둔 건을 배정하지 못했습니다: " + opsCase.caseId());
        }
        alerts.requestAssigned(opsCase, operator, now);
        return mapper.toAssignResult(
                opsCase.caseId(),
                opsCase.assignSeq() + 1,
                new Assignment(operator.accountId(), operator.stateVersion(), now));
    }
}
