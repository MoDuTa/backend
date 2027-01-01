package com.moduta.billing.api.ops.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-BIL-19 실패 확정 뒤 차액 환불 재시작. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RestartDiffRefundResponse {
    private final String caseId;
    private final String refundReasonId;
    private final int attemptSeq;
    private final int amount;
    private final String status;
}
