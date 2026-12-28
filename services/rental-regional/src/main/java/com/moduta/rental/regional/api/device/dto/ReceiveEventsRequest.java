package com.moduta.rental.regional.api.device.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-11 단말 사건 기록 수신 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReceiveEventsRequest {

    @NotBlank
    @Size(min = 44, max = 44)
    private @Nullable String deviceKey;

    @NotBlank
    private @Nullable String signedPayload;

    @NotBlank
    private @Nullable String signature;

    /** 빠지거나 null이면 빈 목록이 되어 거절된다. */
    @Size(min = 1, max = 100)
    @JsonSetter(nulls = Nulls.SKIP)
    private List<@NotNull @Valid SignedValueRequest> events = List.of();
}
