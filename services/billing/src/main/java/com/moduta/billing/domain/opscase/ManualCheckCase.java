package com.moduta.billing.domain.opscase;

import java.time.OffsetDateTime;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 담당자에게 배정해 처리하는 저장된 건(ERD 3.16의 {@code handling = ASSIGN}).
 *
 * @param targetId 대상 번호. 차액 환불 실패 건은 처음 실패한 시도의 환불 사유 번호다(D-BIL-68)
 * @param detail 받은 값과 저장한 값처럼 확인에 필요한 내용
 * @param assignment 지금 배정. 배정 대기면 null
 * @param assignSeq 배정 변경 순서
 * @param closedAt 열려 있으면 null
 */
public record ManualCheckCase(
        String caseId,
        OpsCaseType type,
        OpsCaseTarget target,
        String targetId,
        @Nullable String tenantId,
        @Nullable String userId,
        @Nullable Map<String, @Nullable Object> detail,
        @Nullable Assignment assignment,
        long assignSeq,
        OffsetDateTime openedAt,
        @Nullable OffsetDateTime closedAt) {

    /**
     * 배정 하나.
     *
     * @param assigneeVersion 배정 당시의 계정 상태 버전
     */
    public record Assignment(String assigneeId, long assigneeVersion, OffsetDateTime assignedAt) {}

    public boolean isClosed() {
        return closedAt != null;
    }

    /** 이 계정의 지금 버전에 배정된 건인지. 중지됐다가 재개된 계정의 옛 배정은 아니다(D-BIL-42). */
    public boolean isAssignedTo(BillingOperator operator) {
        return assignment != null
                && assignment.assigneeId().equals(operator.accountId())
                && assignment.assigneeVersion() == operator.stateVersion();
    }
}
