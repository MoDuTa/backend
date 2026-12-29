package com.moduta.payment.api.internal.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-PAY-10 거래가 있는 지자체 목록 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlyTenantsResponse {
    private final String month;
    private final List<String> tenantIds;
}
