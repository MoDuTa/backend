package com.moduta.rental.central.domain.fee;

/**
 * 대여의 첫 확정 요금. 정정은 새 대여를 막지 않으므로 여기 담지 않는다(D-RNT-113).
 *
 * @param amount 확정 요금(원). 0원이면 막지 않는다
 */
public record FirstFee(String rentalId, String tenantId, String userId, int amount) {

    /** 첫 확정의 확정 차수 */
    public static final int REVISION = 1;
}
