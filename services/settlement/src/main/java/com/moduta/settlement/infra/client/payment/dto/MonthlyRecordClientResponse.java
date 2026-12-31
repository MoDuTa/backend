package com.moduta.settlement.infra.client.payment.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-PAY-12 응답의 한 줄. 결제 항목과 환불이 함께 쓰며 정산이 쓰는 필드만 둔다. 회원 번호는 읽지 않는다(ERD 4장). */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MonthlyRecordClientResponse {
    private @Nullable String paymentId;
    private @Nullable String paymentItemId;
    private @Nullable String tenantId;
    private @Nullable String itemType;
    private @Nullable Integer amount;

    private @Nullable Integer cardAmount;
    private @Nullable Integer mileageAmount;
    private @Nullable OffsetDateTime closedAt;

    private @Nullable String refundId;
    private @Nullable Integer cardCancelAmount;
    private @Nullable Integer mileageRestoreAmount;
    private @Nullable OffsetDateTime completedAt;
}
