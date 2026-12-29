package com.moduta.billing.application.pass.dto;

/** 내 이용권 목록에서 볼 범위(API-BIL-03 scope) */
public enum MyPassScope {
    ALL,
    /** 보유 중. 승계 대기도 함께 보인다 */
    HOLDING,
    /** 만료·환불·소멸된 지난 이용권 */
    PAST
}
