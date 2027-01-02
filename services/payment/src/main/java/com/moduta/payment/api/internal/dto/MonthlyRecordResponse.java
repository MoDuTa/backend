package com.moduta.payment.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-12 월 항목 목록의 한 줄. 받은 종류에 없는 필드는 응답에 넣지 않는다 */
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlyRecordResponse {
    private final String paymentId;
    private final String paymentItemId;
    private final String userId;
    private final String tenantId;
    private final String itemType;
    private final int amount;

    private final @Nullable String sourceType;
    private final @Nullable String sourceId;
    private final @Nullable String sourceItemId;
    private final @Nullable Integer cardAmount;
    private final @Nullable Integer mileageAmount;
    private final @Nullable OffsetDateTime closedAt;

    private final @Nullable String refundId;
    private final @Nullable String refundReasonId;
    private final @Nullable Integer cardCancelAmount;
    private final @Nullable Integer mileageRestoreAmount;
    private final @Nullable OffsetDateTime completedAt;
}
