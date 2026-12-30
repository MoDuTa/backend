package com.moduta.rental.regional.domain.rent;

/** billing이 대여를 막은 사유(API-BIL-20·21). */
public enum PassRejection {
    /** 전국 미납으로 대여 제한 */
    ARREARS,
    /** 탈퇴 처리 중 */
    WITHDRAWAL_IN_PROGRESS,
    /** 쓸 수 있는 이용권이 없거나 만료됨 */
    PASS_REQUIRED,
    /** 이용권 환불 중 */
    PASS_REFUNDING,
    /** 이 요청의 사용 표시가 이미 해제됐거나 다른 내용으로 쓰임 */
    USAGE_CLOSED
}
