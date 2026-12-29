package com.moduta.payment.api.internal.dto;

import com.moduta.payment.api.UuidV7;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-PAY-08 결제 환불. 항목의 잔액 안인지는 기능이 확인한다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefundPaymentRequest {

    /** 이용권 환불이면 UUIDv7, 차액 환불이면 업무값을 이은 문자열이라 길이만 본다(Billing D-BIL-49). */
    @NotBlank
    @Size(max = 80)
    private @Nullable String refundReasonId;

    @NotNull
    @Pattern(regexp = UuidV7.PATTERN)
    private @Nullable String paymentId;

    @NotNull
    @Pattern(regexp = UuidV7.PATTERN)
    private @Nullable String paymentItemId;

    @NotNull
    @Positive
    private @Nullable Integer amount;
}
