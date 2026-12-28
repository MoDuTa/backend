package com.moduta.mileage.application.port;

import java.time.Instant;
import java.time.LocalDate;

/**
 * F-MIL-02·05·06·10에서 예산 상태나 지자체 상태가 바뀐 뒤 F-MIL-05 대여소 대상 재판정/일괄 중단을 호출하는 경계 포트.
 *
 * <p>예산 행 잠금 밖(커밋 이후)에서 호출한다(D-MIL-21).
 */
public interface StationTargetRejudgePort {

    /** F-MIL-02 A2·F-MIL-06 E1 소진 중단 전환 후 해당 지자체 대여소 대상을 모두 '없음'으로 바꾼다. */
    void stopTargetsOnBudgetExhausted(String tenantId, LocalDate targetMonth, int exhaustSeq);

    /** F-MIL-02 A3 증액 재개 또는 F-MIL-10 자동 배정 저장 후 최신 정책 기준으로 대여소 대상을 재판정한다. */
    void rejudgeTargetsOnBudgetResumed(String tenantId, LocalDate targetMonth);

    /** F-MIL-05 5단계 지자체 실제 상태 변경 확정(APPLY) 시 실제 적용 시각(appliedAt) 기준으로 대상을 재판정한다. */
    void rejudgeOnTenantApply(String tenantId, long appliedNo, Instant appliedAt);
}
