package com.moduta.rental.regional.api.me.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-08 임시잠금 해제 승인 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApproveTempUnlockRequest {

    @NotNull
    @Valid
    private @Nullable SignedTextRequest deviceResponse;

    @Valid
    private @Nullable SignedTextRequest sealedRecords;
}
