package com.moduta.rental.regional.domain.device;

/**
 * 단말이 허가값 하나를 실행하지 않았다고 서명한 거절(R-RNT-05 1번).
 *
 * @param permitRef 발급했던 허가값의 서명 값
 */
public record NotExecutedProof(String requestId, String deviceNonce, String permitRef, DeviceTime sentAt) {}
