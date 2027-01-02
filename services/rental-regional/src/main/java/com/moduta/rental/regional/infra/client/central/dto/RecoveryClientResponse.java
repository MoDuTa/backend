package com.moduta.rental.regional.infra.client.central.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-50 응답 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecoveryClientResponse {
    private @Nullable Boolean accepted;
}
