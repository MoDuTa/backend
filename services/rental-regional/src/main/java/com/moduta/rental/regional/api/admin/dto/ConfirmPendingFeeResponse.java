package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-20 요금 항목 없음 건의 정책 버전 지정·확정 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ConfirmPendingFeeResponse {
    private final String rentalId;
    private final String policyVersion;
    private final int feeRevision;
    private final int feeAmount;
    private final OffsetDateTime confirmedAt;
}
