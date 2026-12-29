package com.moduta.payment.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-04 지자체 결제 목록의 한 줄 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TenantPaymentResponse {
    private final String paymentId;
    private final String userId;
    private final String sourceType;
    private final String itemType;
    private final int itemCount;
    private final int amount;
    private final int cardAmount;
    private final int mileageAmount;
    private final String status;

    @JsonProperty("isMock")
    private final boolean mock;

    private final OffsetDateTime createdAt;
    private final @Nullable OffsetDateTime closedAt;
}
