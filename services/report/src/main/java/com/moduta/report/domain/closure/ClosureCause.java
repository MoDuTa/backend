package com.moduta.report.domain.closure;

import com.moduta.report.domain.report.CloseReason;

/** D-RPT-04·F-RPT-07 신고를 일괄 종료시키는 회수 종결 사유. */
public enum ClosureCause {
    /** 정비센터 입고 완료(EV-FOP-02) */
    INTAKE_DONE(CloseReason.INTAKE_DONE),
    /** 장기 미회수 Y(EV-RNT-04) */
    LONG_UNRECOVERED(CloseReason.LONG_UNRECOVERED),
    /** 고장 신고 사유 해제(EV-BIK-03) */
    BREAKDOWN_CLEARED(CloseReason.BREAKDOWN_CLEARED);

    private final CloseReason closeReason;

    ClosureCause(CloseReason closeReason) {
        this.closeReason = closeReason;
    }

    public CloseReason toCloseReason() {
        return closeReason;
    }
}
