package com.moduta.rental.regional.application.copy.dto;

/**
 * 답을 커밋한 뒤 지자체 상태를 tenant와 대조하라는 요청
 *
 * @param endAppliedNo 사본이 아직 반영하지 못한 종료 확정 번호
 */
public record SyncTenantStatusCommand(long endAppliedNo) {}
