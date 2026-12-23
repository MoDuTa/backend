package com.moduta.simulator.application.pg.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-13 거래 조회 응답. 승인 확인 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetMockPaymentResult {
    private final String paymentId;
    /** {@code APPROVED}, {@code DECLINED}, {@code NOT_FOUND}. 거래 없음이면 아래 값이 모두 null */
    private final String result;

    private final @Nullable Integer amount;
    private final @Nullable Integer canceledTotal;
    private final @Nullable OffsetDateTime requestedAt;
}
