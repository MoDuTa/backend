package com.moduta.billing.application.pass.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-16 대여 확정과 이용권 유효기간 시작. 확정된 대여. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ConfirmPassUsageCommand {
    /** 이벤트 봉투의 지자체 번호 */
    private final String tenantId;

    private final String rentalId;
    private final String rentRequestId;
    private final String userId;
    private final String passId;
    private final OffsetDateTime startedAt;
}
