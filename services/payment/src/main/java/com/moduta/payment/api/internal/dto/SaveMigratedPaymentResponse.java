package com.moduta.payment.api.internal.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-15 기존 서비스 결제 저장 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SaveMigratedPaymentResponse {
    private final String reflectRequestId;
    private final String outcome;
    private final @Nullable String rejectReason;
    private final @Nullable String paymentId;
    private final @Nullable String firstReflectRequestId;
    private final @Nullable MigratedPaymentResponse saved;
}
