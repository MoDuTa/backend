package com.moduta.billing.domain.opscase;

/** 사람이 확인할 일의 종류(ERD 3.16). 구현한 기능이 쓰는 값부터 둔다. */
public enum OpsCaseType {
    /** 이미 끝난 결제 시도에 성공이 옴 */
    LATE_SUCCESS,
    /** 결제 결과의 대상이나 금액이 저장한 것과 다름 */
    RESULT_MISMATCH
}
