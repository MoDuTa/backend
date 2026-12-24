package com.moduta.tenant.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantFlagsResponse {
    @JsonProperty("isSelectable")
    private final boolean selectable;

    @JsonProperty("isMapVisible")
    private final boolean mapVisible;

    @JsonProperty("isPurchaseAllowed")
    private final boolean purchaseAllowed;

    @JsonProperty("isRentalAllowed")
    private final boolean rentalAllowed;

    @JsonProperty("isPolicySaveAllowed")
    private final boolean policySaveAllowed;

    @JsonProperty("isAccountManageAllowed")
    private final boolean accountManageAllowed;

    @JsonProperty("isAssetRegistrationAllowed")
    private final boolean assetRegistrationAllowed;
}
