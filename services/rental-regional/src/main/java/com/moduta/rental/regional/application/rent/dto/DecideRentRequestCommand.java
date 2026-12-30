package com.moduta.rental.regional.application.rent.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 결과 확인 중 대여 요청의 처리 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DecideRentRequestCommand {

    /** 현장 확인 결과(API-RNT-21 {@code decision}) */
    public enum Decision {
        /** 대여 확정 */
        CONFIRM,
        /** 실패 확정(A1) */
        FAIL
    }

    private final String rentRequestId;
    private final Decision decision;

    /** 현장 확인 메모 */
    private final String memo;

    /** 처리하는 관리자의 계정 번호 */
    private final String adminId;

    /** 중앙 MASTER인지. 아니면 이 지자체의 관리자다 */
    private final boolean isCentralMaster;
}
