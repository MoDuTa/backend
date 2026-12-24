package com.moduta.simulator.application.pg.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-05 시뮬레이터 상태 조회. 모의 거래. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetMockTransactionsResult {
    private final @Nullable MockPaymentRecordResult payment;
    private final List<MockCancelRecordResult> cancels;
}
