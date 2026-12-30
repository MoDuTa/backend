package com.moduta.rental.regional.domain.rental;

/** 요금을 정정한 원인(ERD 3.5). 구현한 기능이 남기는 값부터 둔다. */
public enum CorrectionCause {
    /** 늦게 온 단말 잠금 기록으로 종료 시각을 앞당김 */
    EVIDENCE_RETURN
}
