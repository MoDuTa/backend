package com.moduta.payment.infra.client.simulator.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-18 승인 확인의 응답에서 쓰는 값 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GetApprovalClientResponse {
    private @Nullable String result;
}
