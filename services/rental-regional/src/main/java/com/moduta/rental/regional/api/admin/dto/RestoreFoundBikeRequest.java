package com.moduta.rental.regional.api.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-22 발견 처리 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RestoreFoundBikeRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String stationId;

    @Size(max = 500)
    private @Nullable String memo;
}
