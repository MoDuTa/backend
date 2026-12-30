package com.moduta.rental.regional.api.admin.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-20 요금 항목 없음 건의 정책 버전 지정·확정 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConfirmPendingFeeRequest {

    @NotBlank
    private @Nullable String policyVersion;
}
