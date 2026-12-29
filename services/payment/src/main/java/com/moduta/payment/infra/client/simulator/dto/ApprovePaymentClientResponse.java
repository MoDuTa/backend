package com.moduta.payment.infra.client.simulator.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-16 승인. 판정에 쓰는 값만 읽는다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApprovePaymentClientResponse {
    private @Nullable String result;
}
