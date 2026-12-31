package com.moduta.settlement.infra.client.payment.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-PAY-10 응답 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MonthlyTenantsClientResponse {
    private @Nullable String month;
    private @Nullable List<@Nullable String> tenantIds;
}
