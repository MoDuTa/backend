package com.moduta.rental.regional.domain.rent;

import java.time.OffsetDateTime;

/**
 * 대여 시도권(ERD 3.1). 승인되면 번호가 그대로 대여 요청과 대여의 번호가 된다(D-RNT-68).
 *
 * @param stationId 사전 조회 때 자전거가 있던 대여소
 * @param rideMinutes 1회 이용 시간(분). billing이 준 값이다(D-RNT-76)
 */
public record RentTicket(
        String rentRequestId,
        String userId,
        String bikeNo,
        String stationId,
        String policyVersion,
        String passId,
        int rideMinutes,
        OffsetDateTime issuedAt) {}
