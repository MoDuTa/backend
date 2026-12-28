package com.moduta.payment.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-09 결제 상태 여러 건 조회의 한 줄 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentStatusResponse {
    private final String paymentId;

    @JsonProperty("isFound")
    private final boolean found;

    private final @Nullable String status;
    private final @Nullable OffsetDateTime closedAt;
    private final @Nullable Long mileageLastSeq;
}
