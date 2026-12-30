package com.moduta.rental.regional.infra.client.billing.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-20 응답에서 쓰는 값 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EligibilityClientResponse {
    @JsonProperty("isEligible")
    private @Nullable Boolean eligible;

    private @Nullable String rejectReason;
    private @Nullable String passId;
    private @Nullable Integer rideMinutes;
}
