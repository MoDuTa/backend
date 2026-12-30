package com.moduta.billing.api.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-23 탈퇴 잠금 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LockWithdrawalRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String userId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String withdrawalRequestId;

    @NotNull
    private @Nullable OffsetDateTime acceptedAt;
}
