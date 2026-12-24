package com.moduta.report.domain.report;

/** F-RPT-03 처리 결정의 rental 반영 상태. */
public enum DecisionStatus {
    /** rental 결과 확인 중 */
    PENDING,
    /** 수락됨 */
    ACCEPTED,
    /** rental 명시적 거절 */
    REJECTED
}
