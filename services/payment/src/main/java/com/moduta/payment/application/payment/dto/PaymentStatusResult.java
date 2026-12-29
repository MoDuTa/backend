package com.moduta.payment.application.payment.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-08 결제 상태 조회. 없는 번호면 번호 말고는 모두 null */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentStatusResult {
    private final String paymentId;
    private final boolean isFound;
    private final @Nullable String status;
    private final @Nullable OffsetDateTime closedAt;
    private final @Nullable Long mileageLastSeq;
}
