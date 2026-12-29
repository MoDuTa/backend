package com.moduta.payment.api.me.dto;

import com.moduta.payment.domain.payment.MockCard;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-PAY-01 결제 승인 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RequestPaymentApprovalRequest {

    @NotNull
    @PositiveOrZero
    private @Nullable Integer mileageAmount;

    /** 카드 결제액이 있을 때 빠졌는지는 결제 금액을 아는 기능이 확인한다. */
    private @Nullable MockCard mockCard;
}
