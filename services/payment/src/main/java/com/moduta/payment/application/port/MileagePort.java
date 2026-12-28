package com.moduta.payment.application.port;

/** 결제에 쓸 마일리지의 보류(mileage). */
public interface MileagePort {

    /**
     * 보류를 요청한다(API-MIL-11). 거절이나 무응답도 예외가 아니라 결과로 돌려준다.
     *
     * @param requestSeq 이번 승인 요청의 차수. mileage는 나중 차수의 사용액으로 보류를 바꾼다
     * @param amount 마일리지 사용액. 1P 이상
     */
    MileageHoldResult hold(String paymentId, long requestSeq, String userId, String tenantId, int amount);
}
