package com.moduta.billing.application.arrears.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 지자체의 현재 미수금(원)과 건수. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReceivableResult {
    private final String tenantId;
    private final long totalAmount;
    private final long count;

    /** 조회한 시각 */
    private final OffsetDateTime asOf;
}
