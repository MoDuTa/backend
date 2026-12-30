package com.moduta.billing.application.arrears.dto;

/** 미납 목록에서 볼 상태 */
public enum ArrearsScope {
    /** 지금 미납 */
    UNPAID,
    /** 납부 완료와 취소도 포함 */
    ALL
}
