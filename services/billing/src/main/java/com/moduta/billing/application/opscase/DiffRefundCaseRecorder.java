package com.moduta.billing.application.opscase;

import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.opscase.BillingOperator;
import com.moduta.billing.domain.opscase.BillingOperatorRepository;
import com.moduta.billing.domain.opscase.ManualCheckCase;
import com.moduta.billing.domain.opscase.ManualCheckCase.Assignment;
import com.moduta.billing.domain.opscase.ManualCheckCaseRepository;
import com.moduta.billing.domain.opscase.OpsCase;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 차액 환불의 실패를 사람이 확인할 건으로 남기고 배정된 담당자에게 알린다. 정정 하나에 한 건이다(D-BIL-68). */
@Component
@RequiredArgsConstructor
public class DiffRefundCaseRecorder {

    private final OpsCaseRepository opsCases;
    private final ManualCheckCaseRepository cases;
    private final BillingOperatorRepository operators;
    private final DiffRefundRepository diffRefunds;
    private final MemberRepository members;
    private final OperatorAlertRequester alerts;
    private final BusinessNumbers numbers;

    /**
     * 실패가 확정된 시도를 남긴다. 회원 행을 잡은 뒤에 부른다.
     *
     * <p>담당자가 다시 시작한 시도가 또 실패했으면 열린 건을 그대로 쓴다. 담당자가 있으면 배정 변경 순서를 올려 다시 알리고, 없으면 배정 대기 목록에 이미 있다. 순서를 올리지 않으면
     * 받는 쪽이 같은 알림으로 보고 버린다.
     */
    public void recordFailure(DiffRefund failed, String userId, OffsetDateTime now) {
        Optional<ManualCheckCase> open =
                cases.findOpenDiffRefundFailureForUpdate(failed.getRentalId(), failed.getRevision());
        if (open.isEmpty()) {
            // 실패 사유는 시도에 저장했으므로 건에 다시 담지 않는다
            opsCases.insertIfAbsent(new OpsCase(
                    numbers.next(),
                    OpsCaseType.DIFF_REFUND_FAILED,
                    OpsCaseTarget.DIFF_REFUND,
                    failed.getRefundReasonId(),
                    failed.getTenantId(),
                    userId,
                    null,
                    now));
            return;
        }
        ManualCheckCase opsCase = open.get();
        @Nullable Assignment assignment = opsCase.assignment();
        if (assignment != null && cases.renewAssignmentIfUnchanged(opsCase, assignment, now) == 1) {
            alerts.requestFailedAgain(opsCase, assignment, now);
        }
    }

    /**
     * 다시 시작한 시도의 결과를 오래 모르는 것을 담당자에게 한 번 알린다(F-BIL-21 E2). 지금 처리할 수 있는 담당자가 없으면 알리지 않고 다음 확인 때 다시 본다.
     *
     * <p>결과 반영과 같이 회원부터 잡는다. 시도와 건을 잡는 순서가 엇갈려 서로 기다리다 멈추지 않게 한다.
     */
    public void alertUnconfirmed(DiffRefund refund, OffsetDateTime now) {
        diffRefunds.findUserId(refund.getRefundReasonId()).ifPresent(members::findByIdForUpdate);
        cases.findOpenDiffRefundFailureForUpdate(refund.getRentalId(), refund.getRevision())
                .ifPresent(opsCase -> {
                    @Nullable Assignment assignment = opsCase.assignment();
                    if (assignment != null
                            && isHandledBy(opsCase, assignment)
                            && diffRefunds.markOperatorAlertedIfOpen(refund.getRefundReasonId(), now) == 1) {
                        alerts.requestUnconfirmed(opsCase, assignment, refund.getRefundReasonId(), now);
                    }
                });
    }

    private boolean isHandledBy(ManualCheckCase opsCase, Assignment assignment) {
        return operators
                .find(assignment.assigneeId())
                .filter(BillingOperator::canHandle)
                .filter(opsCase::isAssignedTo)
                .isPresent();
    }
}
