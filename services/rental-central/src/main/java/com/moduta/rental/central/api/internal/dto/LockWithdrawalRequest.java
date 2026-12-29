package com.moduta.rental.central.api.internal.dto;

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

    /** UUIDv7 */
    @NotNull
    @Pattern(regexp = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    private @Nullable String userId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String withdrawalRequestId;

    @NotNull
    private @Nullable OffsetDateTime requestedAt;
}
