package com.moduta.billing.api.me.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-02 이용권 구매 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PurchasePassRequest {

    @NotBlank
    @Pattern(regexp = "[0-9]{3}")
    private @Nullable String tenantId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String productId;

    /** API-BIL-01이 돌려준 변경 순서 */
    @NotNull
    @PositiveOrZero
    private @Nullable Long confirmedChangeSeq;
}
