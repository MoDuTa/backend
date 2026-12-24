package com.moduta.billing.application.pass.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시. 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MarkPassUsageCommand {
    private final String rentRequestId;
    private final String userId;
    private final String tenantId;
    private final String passId;
}
