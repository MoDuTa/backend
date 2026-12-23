package com.moduta.simulator.application.pg.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-13 거래 조회 응답. 취소 확인 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetMockCancelResult {
    private final String refundId;
    /** {@code CANCELED}, {@code CANCEL_DECLINED}, {@code NOT_FOUND}. 취소 기록 없음이면 아래 값이 모두 null */
    private final String result;

    private final @Nullable String paymentId;
    private final @Nullable Integer cancelAmount;
    private final @Nullable String declineReason;
    private final @Nullable OffsetDateTime processedAt;
}
