package com.moduta.rental.central.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-54 조회 전환 기록 응답. 요청한 차수의 지금 상태다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SwitchHandoverResponse {
    private final String prevTenantId;

    @JsonProperty("isSwitched")
    private final boolean switched;

    private final @Nullable OffsetDateTime switchedAt;
    private final @Nullable OffsetDateTime invalidatedAt;
}
