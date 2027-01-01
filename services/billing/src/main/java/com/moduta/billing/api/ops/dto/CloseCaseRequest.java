package com.moduta.billing.api.ops.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-18 원거래 대조 결과 기록과 종료 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CloseCaseRequest {

    @NotBlank
    @Size(max = 2000)
    private @Nullable String checkResult;

    @NotBlank
    @Size(max = 2000)
    private @Nullable String reason;
}
