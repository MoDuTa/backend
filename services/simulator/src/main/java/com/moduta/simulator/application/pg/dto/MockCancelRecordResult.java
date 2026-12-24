package com.moduta.simulator.application.pg.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-05 시뮬레이터 상태 조회. 취소 기록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MockCancelRecordResult {
    private final String refundId;
    private final String paymentId;
    private final int cancelAmount;
    private final String result;
    private final @Nullable String declineReason;
    private final OffsetDateTime processedAt;
}
