package com.moduta.payment.application.payment.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 시민에게 답하는 본인 결제의 지금 상태(F-PAY-01·02·08). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyPaymentResult {
    private final String paymentId;
    private final String status;

    /** 승인 요청을 처리했지만 결제가 대기로 남았을 때만 있다. */
    private final @Nullable String pendingReason;

    private final int amount;
    private final int cardAmount;
    private final int mileageAmount;
    private final OffsetDateTime expiresAt;
    private final @Nullable OffsetDateTime closedAt;
}
