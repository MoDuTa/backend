package com.moduta.billing.domain.charge;

/** 차액 환불 시도의 상태(ERD 3.15) */
public enum DiffRefundStatus {
    /** 저장만 하고 payment에 아직 요청하지 않음 */
    WAITING,
    /** payment에 요청하고 결과를 기다림 */
    REQUESTED,
    COMPLETED,
    /** 실패가 확정됨. 정정은 사람이 확인한다 */
    FAILED
}
