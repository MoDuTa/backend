package com.moduta.simulator.application.pg.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-12 결제 승인·취소 응답. 취소 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CancelPaymentResult {
    private final String refundId;
    private final String paymentId;
    private final String result;
    private final @Nullable String declineReason;
    private final int cancelAmount;
    /** 답하는 때의 취소됨 누계. 원 결제 기록이 없거나 아직 보이지 않으면 null */
    private final @Nullable Integer canceledTotal;

    private final OffsetDateTime processedAt;
}
