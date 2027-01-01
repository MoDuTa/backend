package com.moduta.billing.application.opscase.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-21 수동 확인 종료. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CloseMyCaseCommand {
    private final String caseId;
    private final String operatorId;

    /** 로그인 당시의 계정 상태 버전. Gateway가 주지 않았으면 null */
    private final @Nullable Long loginVersion;

    /** 원거래 대조 결과 */
    private final String checkResult;

    /** 조치 사유 */
    private final String reason;
}
