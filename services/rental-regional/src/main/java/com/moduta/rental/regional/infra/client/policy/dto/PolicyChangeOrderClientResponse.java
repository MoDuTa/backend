package com.moduta.rental.regional.infra.client.policy.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-POL-18 응답 한 줄 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicyChangeOrderClientResponse {
    private @Nullable String tenantId;
    private @Nullable Long lastChangeNo;
}
