package com.moduta.rental.regional.domain.anomaly;

import org.jspecify.annotations.Nullable;

/** 예외 목록의 건을 처리하는 곳(API-RNT-18의 nextAction) */
public enum NextAction {
    /** 결과 확인 중 대여 요청 처리(API-RNT-21) */
    DECIDE_REQUEST,
    /** 정책 버전을 지정해 요금 확정(API-RNT-20) */
    CONFIRM_FEE,
    /** 확인 후 닫기(API-RNT-19) */
    CLOSE,
    /** station의 점검 건에서 처리 */
    STATION_INSPECTION,
    /** field-ops에서 회수를 수동 배정 */
    MANUAL_RECOVERY;

    /**
     * 종류로 정한다. 닫힌 건도 같다.
     *
     * @param type 이관된 대여 요청이면 null
     */
    public static NextAction of(@Nullable AnomalyType type) {
        return switch (type) {
            case null -> DECIDE_REQUEST;
            case NO_FEE_ITEMS -> CONFIRM_FEE;
            case BEACON_SUSPECT -> STATION_INSPECTION;
            case FOUND_OTHER_TENANT -> MANUAL_RECOVERY;
            default -> CLOSE;
        };
    }
}
