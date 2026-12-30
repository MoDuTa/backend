package com.moduta.rental.regional.domain.rental;

/**
 * 철거 전에 넘길 대여 한 건의 요약
 *
 * @param rideId 대여 번호나 이관 대여의 이력 번호
 * @param feeRevision 마지막 확정 차수. 이관 대여와 요금 미확정은 0이다
 */
public record SourceRide(String rideId, int feeRevision) {}
