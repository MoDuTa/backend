package com.moduta.rental.central.api.internal.dto;

import com.moduta.rental.central.api.NumberPattern;
import com.moduta.rental.central.domain.slot.BlockReason;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-50 다른 지역 건 복구 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AcceptRecoveryRequest {

    @NotNull
    @Pattern(regexp = NumberPattern.USER_ID)
    private @Nullable String userId;

    @NotNull
    private @Nullable BlockReason blockReason;

    /** 막고 있는 대여의 지자체. 부른 지역과 다르다 */
    @NotNull
    @Pattern(regexp = NumberPattern.TENANT_ID)
    private @Nullable String originTenantId;

    @NotNull
    @Pattern(regexp = NumberPattern.RENT_REQUEST_ID)
    private @Nullable String rentRequestId;

    @AssertTrue
    public boolean isRentRequestOfOrigin() {
        return originTenantId == null || rentRequestId == null || rentRequestId.startsWith(originTenantId);
    }
}
