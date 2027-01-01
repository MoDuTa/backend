package com.moduta.prediction.domain.mileage;

import org.jspecify.annotations.Nullable;

/**
 * 대여소 하나의 10분 마일리지 정책. AI가 정한 금액 그대로다.
 *
 * @param policyReason 규칙으로 대신 정한 사유. 없으면 null
 */
public record MileagePolicy(
        String stationId,
        int rentAmount,
        int returnAmount,
        String policy,
        String policyVersion,
        @Nullable String policyReason) {

    public boolean isRentPaid() {
        return rentAmount > 0;
    }

    public boolean isReturnPaid() {
        return returnAmount > 0;
    }
}
