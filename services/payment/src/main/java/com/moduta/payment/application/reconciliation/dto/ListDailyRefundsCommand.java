package com.moduta.payment.application.reconciliation.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-09 월 대사·환불 대조 자료 제공. 하루 환불 목록을 고르는 조건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListDailyRefundsCommand {
    private final String tenantId;
    private final String date;
    private final @Nullable String cursor;
    private final int size;
}
