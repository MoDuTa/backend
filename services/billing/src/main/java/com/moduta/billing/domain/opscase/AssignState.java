package com.moduta.billing.domain.opscase;

/** 배정 목록에서 볼 건(API-BIL-14). */
public enum AssignState {
    /** 배정 대기 */
    WAITING,
    /** 배정됨 */
    ASSIGNED,
    ALL
}
