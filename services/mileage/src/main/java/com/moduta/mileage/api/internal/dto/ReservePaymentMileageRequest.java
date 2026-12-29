package com.moduta.mileage.api.internal.dto;

import org.jspecify.annotations.Nullable;

/** API-MIL-11 결제 마일리지 보류 요청. */
public record ReservePaymentMileageRequest(
        @Nullable String paymentId,
        @Nullable Long requestSeq,
        @Nullable String userId,
        @Nullable String tenantId,
        @Nullable Integer amount) {}
