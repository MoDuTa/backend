package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;

/**
 * 대여의 첫 확정 요금(차수 1).
 *
 * @param policyVersion 요금 항목을 고정한 정책 버전
 */
public record FirstFee(String rentalId, String policyVersion, int amount, OffsetDateTime confirmedAt) {

    public static final int REVISION = 1;
}
