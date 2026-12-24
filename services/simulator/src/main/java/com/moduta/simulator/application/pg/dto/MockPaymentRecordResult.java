package com.moduta.simulator.application.pg.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-05 시뮬레이터 상태 조회. 승인 기록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MockPaymentRecordResult {
    private final String paymentId;
    private final int amount;
    private final String mockCard;
    private final String result;
    private final OffsetDateTime requestedAt;
    private final OffsetDateTime visibleAt;
    private final int canceledTotal;
}
