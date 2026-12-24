package com.moduta.simulator.api.ops.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-10 모의 거래 조회 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetMockTransactionsResponse {
    private final @Nullable MockPaymentResponse payment;
    private final List<MockCancelResponse> cancels;
}
