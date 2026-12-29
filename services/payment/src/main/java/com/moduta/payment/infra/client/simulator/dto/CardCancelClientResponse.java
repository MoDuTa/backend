package com.moduta.payment.infra.client.simulator.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-17 부분·전체 취소와 API-SIM-19 취소 확인의 응답에서 쓰는 값 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CardCancelClientResponse {
    private @Nullable String result;
    private @Nullable String declineReason;
}
