package com.moduta.rental.central.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import com.moduta.rental.central.api.NumberPattern;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-48 자리 잡기 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OccupySlotRequest implements TenantScopedRequest {

    @NotNull
    @Pattern(regexp = NumberPattern.TENANT_ID)
    private @Nullable String tenantId;

    @NotNull
    @Pattern(regexp = NumberPattern.RENT_REQUEST_ID)
    private @Nullable String rentRequestId;

    @AssertTrue
    public boolean isRentRequestOfTenant() {
        return tenantId == null || rentRequestId == null || rentRequestId.startsWith(tenantId);
    }
}
