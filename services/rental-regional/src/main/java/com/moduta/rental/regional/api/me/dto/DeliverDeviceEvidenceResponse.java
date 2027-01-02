package com.moduta.rental.regional.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-04 단말 증거 전달 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DeliverDeviceEvidenceResponse {

    private final List<EvidenceResultResponse> results;
    private final @Nullable ReadRentRequestResponse rentRequest;
    private final @Nullable DeliveredRentalResponse rental;
    private final @Nullable String returnDenyReason;

    @JsonProperty("isLockIncomplete")
    private final boolean lockIncomplete;
}
