package com.moduta.billing.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-BIL-13 지자체 현재 미수금 조회. 금액은 원 단위의 문자열이다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReceivableResponse {
    private final String tenantId;
    private final String totalAmount;
    private final long count;
    private final OffsetDateTime asOf;
}
