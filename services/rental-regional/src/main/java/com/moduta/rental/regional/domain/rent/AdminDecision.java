package com.moduta.rental.regional.domain.rent;

/**
 * 관리자가 결과 확인 중 대여 요청을 처리한 기록(F-RNT-08).
 *
 * @param decidedBy 처리한 관리자 계정 번호
 * @param memo 현장 확인 메모
 */
public record AdminDecision(String decidedBy, String memo) {}
