package com.moduta.payment.infra.client.mileage.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-MIL-11 결제 마일리지 보류. 판정에 쓰는 값만 읽는다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class HoldMileageClientResponse {
    private @Nullable String status;
}
