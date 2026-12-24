package com.moduta.rental.regional.application.port;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.rental.regional.domain.rental.OpenRental;
import java.time.OffsetDateTime;

/** EV-RNT-07 알림 요청 */
public interface NotificationEventPort {

    /** 지자체 운영 중지·종료를 대여 중인 이용자에게 알린다. */
    void requestTenantStopped(
            String causeId, OpenRental rental, AppliedTenantStatus<Boolean> applied, OffsetDateTime validUntil);
}
