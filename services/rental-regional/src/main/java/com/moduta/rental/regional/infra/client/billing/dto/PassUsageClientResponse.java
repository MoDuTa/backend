package com.moduta.rental.regional.infra.client.billing.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-21·22 응답에서 쓰는 값 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PassUsageClientResponse {
    private @Nullable String rentRequestId;
    private @Nullable String status;
}
