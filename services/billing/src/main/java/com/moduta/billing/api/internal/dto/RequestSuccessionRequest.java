package com.moduta.billing.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.billing.api.UuidV7;
import com.moduta.common.web.auth.TenantScopedRequest;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-24 이용권 승계 요청. 이용 시간과 유효기간이 없거나 0 이하인 건은 거절하지 않고 보류하므로 여기서 막지 않는다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RequestSuccessionRequest implements TenantScopedRequest {

    @NotNull
    @Pattern(regexp = UuidV7.PATTERN)
    private @Nullable String successionRequestId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String userId;

    @NotBlank
    private @Nullable String tenantId;

    @NotNull
    @Pattern(regexp = "[A-Z0-9_]{1,40}")
    private @Nullable String sourceSystemId;

    @NotBlank
    @Size(max = 80)
    private @Nullable String sourcePassId;

    @NotBlank
    @Size(max = 100)
    private @Nullable String productName;

    @NotNull
    @JsonProperty("isUsed")
    private @Nullable Boolean isUsed;

    private @Nullable Integer rideMinutes;
    private @Nullable Integer validDays;
    private @Nullable OffsetDateTime sourceStartedAt;
    private @Nullable OffsetDateTime sourceExpiresAt;

    @NotNull
    @Pattern(regexp = "ACTIVE|EXPIRED|CANCELED|REFUNDED")
    private @Nullable String sourceStatus;

    private @Nullable List<@NotBlank String> unsupportedConditions;

    /** 원래 시작·만료 시각은 이미 쓰기 시작한 이용권에만 있고, 그때는 둘 다 있다. */
    @AssertTrue
    public boolean isSourcePeriodGiven() {
        if (isUsed == null) {
            return true;
        }
        return isUsed
                ? sourceStartedAt != null && sourceExpiresAt != null
                : sourceStartedAt == null && sourceExpiresAt == null;
    }
}
