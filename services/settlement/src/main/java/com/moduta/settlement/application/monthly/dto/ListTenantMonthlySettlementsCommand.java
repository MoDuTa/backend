package com.moduta.settlement.application.monthly.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SET-01 지자체 정산 내역 조회. 정산월은 받은 문자열 그대로다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListTenantMonthlySettlementsCommand {
    /** 요청한 관리자의 소속 지자체 */
    private final String tenantId;

    private final String fromMonth;
    private final String toMonth;
}
