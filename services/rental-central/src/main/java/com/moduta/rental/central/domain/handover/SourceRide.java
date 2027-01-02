package com.moduta.rental.central.domain.handover;

/**
 * 지역 원본의 요약 한 건(ERD 3.44).
 *
 * @param feeRevision 최종 차수. 이관 대여와 요금 미확정은 0이다
 */
public record SourceRide(String rideId, int feeRevision) {}
