package com.moduta.simulator.api.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-17 부분·전체 취소 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CancelPaymentRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String refundId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String paymentId;

    /** 빠지면 0이 되어 거절된다. */
    @Positive
    private int cancelAmount;
}
