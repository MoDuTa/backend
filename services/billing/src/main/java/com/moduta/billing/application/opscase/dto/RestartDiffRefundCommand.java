package com.moduta.billing.application.opscase.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-21 실패가 확정된 차액 환불의 재시작. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RestartDiffRefundCommand {
    private final String caseId;
    private final String operatorId;

    /** 로그인 당시의 계정 상태 버전. Gateway가 주지 않았으면 null */
    private final @Nullable Long loginVersion;

    /** 상세에서 읽은, 실패가 확정된 시도의 순번 */
    private final int expectedAttemptSeq;

    /** 원거래 대조 결과 */
    private final String checkResult;

    /** 조치 사유 */
    private final String reason;
}
