package com.moduta.rental.regional.application.permit;

import com.moduta.rental.regional.domain.permit.PermitPurpose;

/**
 * 허가값에 담는 값(API 명세서 1.3).
 *
 * @param deviceNonce 단말 응답에 적힌 문자열 그대로
 * @param sessionKeyEnc 단말 임시 공개키로 암호화한 세션 키(Base64)
 * @param sessionValidSeconds 단말이 받은 때부터 세션 키를 쓸 수 있는 시간
 * @param ackSeq 그 단말의 사건을 어디까지 받았는지
 */
public record PermitContent(
        PermitPurpose purpose,
        String bikeNo,
        String rentalId,
        String requestId,
        String deviceNonce,
        String sessionKeyEnc,
        long sessionValidSeconds,
        long ackSeq) {}
