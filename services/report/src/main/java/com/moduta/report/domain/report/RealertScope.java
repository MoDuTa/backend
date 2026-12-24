package com.moduta.report.domain.report;

/** F-RPT-09 도난 보류 재알림 수신 범위. */
public enum RealertScope {
    /** 운영 종료 확정 전: 관할 지자체 관리자 상세 + 중앙 MASTER 집계 */
    TENANT_AND_CENTRAL,
    /** 운영 종료 확정 후: 중앙 MASTER 상세만 */
    CENTRAL_ONLY
}
