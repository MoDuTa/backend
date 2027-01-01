package com.moduta.billing.domain.opscase;

/** 확인할 건의 대상 종류(ERD 3.16). 구현한 기능이 쓰는 값부터 둔다. */
public enum OpsCaseTarget {
    /** 구매 주문 */
    ORDER,
    /** 미납 결제 요청 */
    ARREARS_PAYMENT,
    /** 이용권 환불 시도. 대상 번호는 환불 시도 번호다 */
    PASS_REFUND,
    /** 차액 환불 시도. 대상 번호는 환불 사유 번호다 */
    DIFF_REFUND,
    /** 받은 확정 차수. 대상 번호는 {@code 대여 번호:차수}다 */
    CHARGE_REVISION,
    /** 이용권 사용 기록. 대상 번호는 대여 요청 번호다 */
    PASS_USAGE,
    /** 탈퇴 요청. 대상 번호는 확정으로 온 탈퇴 요청 번호다 */
    WITHDRAWAL
}
