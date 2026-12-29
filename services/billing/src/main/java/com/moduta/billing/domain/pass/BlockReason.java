package com.moduta.billing.domain.pass;

/** 이용권을 사거나 쓸 수 없는 사유(API 명세서 1.2 blockReasons) */
public enum BlockReason {
    WITHDRAWAL_IN_PROGRESS,
    /** 전국 미납 */
    ARREARS,
    /** 지자체 상태 사본의 판정값 */
    TENANT_RESTRICTED,
    /** 만료 전 발급 이용권이 있음 */
    PASS_OWNED,
    PASS_REFUNDING,
    /** 결제 대기 구매 주문이 있음 */
    ORDER_PENDING,
    PRODUCT_NOT_ON_SALE,
    /** 상품이나 현재 정책 버전이 사본에 없음 */
    PRODUCT_NOT_SYNCED,
    PASS_NOT_FOUND,
    PASS_EXPIRED
}
