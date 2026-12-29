package com.moduta.payment.application.payment.dto;

import com.moduta.payment.domain.payment.MockCard;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-01 결제 승인 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RequestPaymentApprovalCommand {
    private final String paymentId;
    private final String userId;
    private final int mileageAmount;
    private final @Nullable MockCard mockCard;
}
