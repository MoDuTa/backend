package com.moduta.billing.infra.event.consume.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-PAY-03 환불 실패. 지자체 번호는 봉투에만 있다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefundFailedPayload {
    private @Nullable String refundId;
    private @Nullable String refundReasonId;
    private @Nullable String paymentId;
    private @Nullable String paymentItemId;
    private @Nullable String failReason;
    private @Nullable String declineReason;
}
