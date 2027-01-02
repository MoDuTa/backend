package com.moduta.billing.application.opscase.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-21 실패가 확정된 차액 환불의 재시작. 새로 연 시도. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RestartDiffRefundResult {

    /** 이번 요청으로 새 시도를 열었는지. 앞 요청이 이미 열었으면 false */
    private final boolean isCreated;

    private final String caseId;
    private final String refundReasonId;
    private final int attemptSeq;
    private final int amount;
    private final String status;
}
