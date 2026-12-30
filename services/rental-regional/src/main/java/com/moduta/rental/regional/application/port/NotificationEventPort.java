package com.moduta.rental.regional.application.port;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.rental.regional.domain.rental.OpenRental;
import com.moduta.rental.regional.domain.rental.StartedRental;
import java.time.OffsetDateTime;

/** EV-RNT-07 알림 요청 */
public interface NotificationEventPort {

    /** 지자체 운영 중지·종료를 대여 중인 이용자에게 알린다. */
    void requestTenantStopped(
            String causeId, OpenRental rental, AppliedTenantStatus<Boolean> applied, OffsetDateTime validUntil);

    /** 뒤늦게 확정했고 아직 이용 중인 대여를 알린다. 반납 예정 시각까지 유효하다. */
    void requestLateConfirmed(String causeId, String userId, StartedRental rental, OffsetDateTime now);
}
