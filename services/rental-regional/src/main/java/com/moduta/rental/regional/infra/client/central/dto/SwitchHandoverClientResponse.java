package com.moduta.rental.regional.infra.client.central.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-54 응답. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SwitchHandoverClientResponse {
    @JsonProperty("isSwitched")
    private @Nullable Boolean switched;

    private @Nullable OffsetDateTime switchedAt;
    private @Nullable OffsetDateTime invalidatedAt;
}
