package com.moduta.tenant.application.tenant.dto;

import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantFlagsResult {
    private final boolean selectable;
    private final boolean mapVisible;
    private final boolean purchaseAllowed;
    private final boolean rentalAllowed;
    private final boolean policySaveAllowed;
    private final boolean accountManageAllowed;
    private final boolean assetRegistrationAllowed;
}
