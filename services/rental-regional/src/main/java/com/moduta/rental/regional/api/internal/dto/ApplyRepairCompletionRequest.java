package com.moduta.rental.regional.api.internal.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-38 센터 정비 완료 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplyRepairCompletionRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String repairNo;

    @NotNull
    @Min(1)
    private @Nullable Long bikeVersion;
}
