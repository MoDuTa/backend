package com.moduta.rental.regional.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import com.moduta.rental.regional.domain.rental.EndReason;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-44 이관 대여 저장 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SaveMigratedRentalRequest implements TenantScopedRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String reflectRequestId;

    /** UUIDv7 */
    @NotNull
    @Pattern(regexp = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    private @Nullable String userId;

    @NotBlank
    private @Nullable String tenantId;

    @NotNull
    @Pattern(regexp = "[A-Z0-9_]{1,40}")
    private @Nullable String legacyOrgId;

    @NotBlank
    @Size(max = 80)
    private @Nullable String legacyRentalId;

    @NotNull
    @Pattern(regexp = "[0-9]{3}-[0-9]{6}")
    private @Nullable String bikeNo;

    @NotBlank
    @Size(max = 40)
    private @Nullable String rentStationId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String returnStationId;

    @NotNull
    private @Nullable OffsetDateTime startedAt;

    @NotNull
    private @Nullable OffsetDateTime endedAt;

    @NotNull
    private @Nullable EndReason endReason;

    @PositiveOrZero
    private @Nullable Integer legacyFee;

    @Pattern(regexp = "KRW")
    private @Nullable String legacyFeeUnit;

    /** 요금과 단위는 함께 있거나 함께 없다. */
    @AssertTrue
    public boolean isFeeUnitGiven() {
        return (legacyFee == null) == (legacyFeeUnit == null);
    }

    @AssertTrue
    public boolean isEndedAfterStart() {
        return startedAt == null || endedAt == null || !endedAt.isBefore(startedAt);
    }
}
