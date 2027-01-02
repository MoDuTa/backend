package com.moduta.rental.central.api.internal.dto;

import com.moduta.rental.central.api.NumberPattern;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-51 탈퇴 잠금 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LockWithdrawalRequest {

    @NotNull
    @Pattern(regexp = NumberPattern.USER_ID)
    private @Nullable String userId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String withdrawalRequestId;

    @NotNull
    private @Nullable OffsetDateTime requestedAt;
}
