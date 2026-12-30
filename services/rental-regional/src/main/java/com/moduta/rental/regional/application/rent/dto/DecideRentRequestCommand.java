package com.moduta.rental.regional.application.rent.dto;

/**
 * 결과 확인 중 대여 요청의 처리.
 *
 * @param memo 현장 확인 메모
 * @param adminId 처리하는 관리자의 계정 번호
 * @param isCentralMaster 중앙 MASTER인지. 아니면 이 지자체의 관리자다
 */
public record DecideRentRequestCommand(
        String rentRequestId, Decision decision, String memo, String adminId, boolean isCentralMaster) {

    /** 현장 확인 결과(API-RNT-21 {@code decision}) */
    public enum Decision {
        /** 대여 확정 */
        CONFIRM,
        /** 실패 확정(A1) */
        FAIL
    }
}
