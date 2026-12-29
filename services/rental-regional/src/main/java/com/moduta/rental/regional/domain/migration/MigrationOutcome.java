package com.moduta.rental.regional.domain.migration;

/** 이관 대여 저장의 결과(API-RNT-44·45). 보류와 없음은 확정한 결과가 아니라서 저장하지 않는다. */
public enum MigrationOutcome {
    /** 이 번호로 저장함 */
    SAVED,
    /** 원본이 같아 처음 저장한 건에 연결함 */
    LINKED,
    /** 최종 거절 */
    REJECTED,
    /** 보류. 사본에 없는 자전거나 대여소가 있음 */
    HELD,
    /** 받은 적이 없거나 확정한 결과가 없음 */
    NONE
}
