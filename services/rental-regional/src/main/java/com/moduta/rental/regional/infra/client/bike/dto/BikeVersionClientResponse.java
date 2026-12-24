package com.moduta.rental.regional.infra.client.bike.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIK-16 응답 한 줄 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BikeVersionClientResponse {
    private @Nullable String bikeNo;
    private @Nullable Long bikeVersion;
}
