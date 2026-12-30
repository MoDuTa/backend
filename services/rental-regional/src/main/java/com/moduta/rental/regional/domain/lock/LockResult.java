package com.moduta.rental.regional.domain.lock;

/** 잠금 판정의 결과(ERD 3.9). 구현한 기능이 남기는 값부터 둔다. */
public enum LockResult {
    /** 반납 */
    RETURNED,
    /** 반납 불가 */
    TEMP_LOCKED,
    /** 상태를 바꾸지 않고 기록만 함 */
    RECORDED
}
