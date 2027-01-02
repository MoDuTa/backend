package com.moduta.payment.application.refund.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-04 지자체 결제 내역 조회. 환불 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TenantRefundResult {
    private final String refundId;
    private final String paymentId;
    private final String paymentItemId;
    private final int amount;
    private final int cardCancelAmount;
    private final int mileageRestoreAmount;
    private final String status;
    private final boolean isMock;
    private final OffsetDateTime acceptedAt;
    private final @Nullable OffsetDateTime completedAt;
}
