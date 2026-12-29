package com.moduta.payment.application.refund.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-04 지자체 결제 내역 조회. 환불을 고르는 조건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListTenantRefundsCommand {
    /** 요청한 관리자의 소속 지자체 */
    private final String tenantId;

    private final String from;
    private final String to;
    private final @Nullable String cursor;
    private final int size;
}
