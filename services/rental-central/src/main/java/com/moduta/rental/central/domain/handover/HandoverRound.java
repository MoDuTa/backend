package com.moduta.rental.central.domain.handover;

/**
 * 인수 검증의 한 차수를 가리키는 번호(ERD 3.43).
 *
 * @param endAppliedNo 운영 종료의 적용 번호
 */
public record HandoverRound(String prevTenantId, long endAppliedNo, int verifyRound) {}
