package com.moduta.billing.domain.member;

/**
 * 탈퇴를 시작할 수 없게 하는 청구 거래(R-BIL-05).
 *
 * @param count 전국에서 센 건수. 1 이상
 */
public record WithdrawalBlock(Reason reason, int count) {

    /** API-BIL-23의 {@code blocks[].reason} */
    public enum Reason {
        ARREARS,
        /** 결제 대기 구매 주문 */
        ORDER_PENDING,
        /** 진행 중인 미납 결제 */
        ARREARS_PAYMENT_CHECKING,
        /** 진행 중인 이용권 환불 */
        PASS_REFUND_CHECKING,
        /** 진행 중인 차액 환불. 수동 확인이 필요한 건을 포함한다 */
        DIFF_REFUND_OPEN
    }
}
