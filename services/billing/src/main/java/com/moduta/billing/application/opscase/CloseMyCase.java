package com.moduta.billing.application.opscase;

import com.moduta.billing.application.opscase.dto.CloseMyCaseCommand;
import com.moduta.billing.application.opscase.dto.CloseMyCaseResult;
import com.moduta.billing.domain.BillingErrorCode;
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
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-21 미결 결제·환불 상태 확인(수동 확인 종료, API-BIL-18). 담당자가 원거래를 대조한 결과와 사유를 남기고 건을 닫는다. 금액과 상태는 바꾸지 않는다.
 *
 * <p>차액 환불 실패 건은 환불이 완료될 때 닫히므로 여기서 닫지 않는다(D-BIL-51).
 */
@Service
@RequiredArgsConstructor
public class CloseMyCase {

    private final OperatorAccess access;
    private final ManualCheckCaseRepository cases;
    private final DatabaseTime databaseTime;

    /** 같은 담당자가 다시 보내면 이미 닫은 결과를 돌려준다. */
    @Transactional
    public CloseMyCaseResult execute(CloseMyCaseCommand command) {
        LogContext.businessId(command.getCaseId());
        BillingOperator operator = access.requireForChange(command.getOperatorId(), command.getLoginVersion());
        ManualCheckCase opsCase = OperatorAccess.requireAssigned(cases.findForUpdate(command.getCaseId()), operator);
        if (opsCase.type() == OpsCaseType.DIFF_REFUND_FAILED) {
            throw new BusinessException(BillingErrorCode.BIL_CASE_TYPE_MISMATCH);
        }
        @Nullable OffsetDateTime closedAt = opsCase.closedAt();
        if (closedAt != null) {
            return new CloseMyCaseResult(opsCase.caseId(), closedAt);
        }
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        CheckRecord check = new CheckRecord(command.getCheckResult(), command.getReason());
        if (cases.closeIfOpen(opsCase.caseId(), operator.accountId(), check, now) == 0) {
            throw new IllegalStateException("잡아 둔 건을 닫지 못했습니다: " + opsCase.caseId());
        }
        return new CloseMyCaseResult(opsCase.caseId(), now);
    }
}
