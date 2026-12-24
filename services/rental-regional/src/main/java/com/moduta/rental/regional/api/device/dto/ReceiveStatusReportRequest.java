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

/** API-RNT-12 단말 상태 보고 수신 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReceiveStatusReportRequest {

    @NotBlank
    @Size(min = 44, max = 44)
    private @Nullable String deviceKey;

    @NotBlank
    private @Nullable String signedPayload;

    @NotBlank
    private @Nullable String signature;

    /** 아직 보내지 못한 사건. 없으면 생략하거나 null로 둘 수 있다. */
    @Size(max = 100)
    @JsonSetter(nulls = Nulls.SKIP)
    private List<@NotNull @Valid SignedValueRequest> events = List.of();
}
