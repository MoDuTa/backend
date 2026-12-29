package com.moduta.mileage.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;

/** API-MIL-11 결제 마일리지 보류 응답. */
@Getter
@Builder
public class ReservePaymentMileageResponse {

    private final String paymentId;
    private final long requestSeq;
    private final String status;
    private final int amount;
    private final OffsetDateTime heldAt;
}
