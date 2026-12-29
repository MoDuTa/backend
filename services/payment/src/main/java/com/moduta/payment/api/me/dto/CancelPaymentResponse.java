package com.moduta.payment.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-02 결제 화면 취소 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CancelPaymentResponse {
    private final String paymentId;
    private final String status;
    private final @Nullable OffsetDateTime closedAt;
}
