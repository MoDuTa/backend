package com.moduta.payment.application.reconciliation.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-PAY-09 월 대사·환불 대조 자료 제공. 그 달에 거래가 있는 지자체 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlyTenantsResult {
    private final String month;
    private final List<String> tenantIds;
}
