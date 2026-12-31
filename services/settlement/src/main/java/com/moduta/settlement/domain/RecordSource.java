package com.moduta.settlement.domain;

/** 수납과 환불이 들어온 경로(ERD 3.3) */
public enum RecordSource {
    /** 이벤트로 받음 */
    EVENT,
    /** 월 정산 확정이 payment 항목 목록에서 찾아 채움(D-SET-10) */
    RECON
}
