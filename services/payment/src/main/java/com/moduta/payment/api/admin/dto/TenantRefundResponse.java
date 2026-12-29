package com.moduta.payment.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-05 지자체 환불 목록의 한 줄 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TenantRefundResponse {
    private final String refundId;
    private final String paymentId;
    private final String paymentItemId;
    private final int amount;
    private final int cardCancelAmount;
    private final int mileageRestoreAmount;
    private final String status;

    @JsonProperty("isMock")
    private final boolean mock;

    private final OffsetDateTime acceptedAt;
    private final @Nullable OffsetDateTime completedAt;
}
