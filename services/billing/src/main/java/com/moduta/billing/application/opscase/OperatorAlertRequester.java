package com.moduta.billing.application.opscase;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.AssignAction;
import com.moduta.billing.application.port.AlertPort.OperatorAlert;
import com.moduta.billing.application.port.AlertPort.OperatorAlertType;
import com.moduta.billing.domain.opscase.BillingOperator;
import com.moduta.billing.domain.opscase.ManualCheckCase;
import com.moduta.billing.domain.opscase.ManualCheckCase.Assignment;
import com.moduta.billing.domain.opscase.ReleasedCase;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 배정이 바뀐 것과 차액 환불의 결과를 오래 모르는 것을 담당 계정에 알린다(EV-BIL-03, D-BIL-36). 배정을 바꾼 트랜잭션에서 부른다. */
@Component
@RequiredArgsConstructor
public class OperatorAlertRequester {

    private static final String CASE_TYPE = "caseType";

    private final AlertPort alerts;

    /**
     * 배정이나 재배정을 새 담당자에게 알린다. 재배정이면 받는 쪽이 이전 담당자의 남은 팝업을 거둔다.
     *
     * @param before 배정을 바꾸기 전에 읽은 건
     */
    public void requestAssigned(ManualCheckCase before, BillingOperator assignee, OffsetDateTime assignedAt) {
        @Nullable Assignment previous = before.assignment();
        @Nullable
        String replacedId =
                previous == null || previous.assigneeId().equals(assignee.accountId()) ? null : previous.assigneeId();
        alerts.requestOperatorAlert(OperatorAlert.builder()
                .type(OperatorAlertType.BIL_MANUAL_CHECK)
                .caseId(before.caseId())
                .tenantId(before.tenantId())
                .assigneeId(assignee.accountId())
                .assigneeVersion(assignee.stateVersion())
                .assignSeq(before.assignSeq() + 1)
                .action(replacedId == null ? AssignAction.ASSIGNED : AssignAction.REASSIGNED)
                .previousAssigneeId(replacedId)
                .occurredAt(assignedAt)
                .params(Map.of(CASE_TYPE, before.type().name()))
                .build());
    }

    /**
     * 다시 시작한 차액 환불이 또 실패한 것을 지금 담당자에게 다시 알린다(D-BIL-68).
     *
     * @param before 배정 변경 순서를 올리기 전에 읽은 건
     */
    public void requestFailedAgain(ManualCheckCase before, Assignment current, OffsetDateTime failedAt) {
        alerts.requestOperatorAlert(OperatorAlert.builder()
                .type(OperatorAlertType.BIL_MANUAL_CHECK)
                .caseId(before.caseId())
                .tenantId(before.tenantId())
                .assigneeId(current.assigneeId())
                .assigneeVersion(current.assigneeVersion())
                .assignSeq(before.assignSeq() + 1)
                .action(AssignAction.ASSIGNED)
                .occurredAt(failedAt)
                .params(Map.of(CASE_TYPE, before.type().name()))
                .build());
    }

    /** 배정이 풀린 것을 전한다. 이전 담당자의 남은 팝업을 거두는 용도이고 새 알림은 생기지 않는다. */
    public void requestReleased(ReleasedCase released, String previousAssigneeId, OffsetDateTime releasedAt) {
        alerts.requestOperatorAlert(OperatorAlert.builder()
                .type(OperatorAlertType.BIL_MANUAL_CHECK)
                .caseId(released.caseId())
                .tenantId(released.tenantId())
                .assignSeq(released.assignSeq())
                .action(AssignAction.RELEASED)
                .previousAssigneeId(previousAssigneeId)
                .occurredAt(releasedAt)
                .params(Map.of(CASE_TYPE, released.type().name()))
                .build());
    }

    /** 다시 시작한 차액 환불의 결과를 오래 모르는 것을 지금 담당자에게 알린다(F-BIL-21 E2). */
    public void requestUnconfirmed(
            ManualCheckCase opsCase, Assignment current, String refundReasonId, OffsetDateTime alertedAt) {
        alerts.requestOperatorAlert(OperatorAlert.builder()
                .type(OperatorAlertType.BIL_DIFF_REFUND_UNCONFIRMED)
                .caseId(opsCase.caseId())
                .tenantId(opsCase.tenantId())
                .assigneeId(current.assigneeId())
                .assigneeVersion(current.assigneeVersion())
                .assignSeq(opsCase.assignSeq())
                .occurredAt(alertedAt)
                .params(Map.of(CASE_TYPE, opsCase.type().name(), "refundReasonId", refundReasonId))
                .build());
    }
}
