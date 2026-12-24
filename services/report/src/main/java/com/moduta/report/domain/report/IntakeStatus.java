package com.moduta.report.domain.report;

/** D-RPT-18 rental 접수 반영 상태. */
public enum IntakeStatus {
    /** rental 반영 결과 확인 중 */
    PENDING,
    /** 접수 확정 */
    CONFIRMED,
    /** rental 거절로 닫힘 */
    REJECTED
}
