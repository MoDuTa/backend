package com.moduta.rental.regional.application.port;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.rental.regional.domain.lock.DenyReason;
import com.moduta.rental.regional.domain.rental.OpenRental;
import com.moduta.rental.regional.domain.rental.RideEnd;
import com.moduta.rental.regional.domain.rental.StartedRental;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** EV-RNT-07 알림 요청 */
public interface NotificationEventPort {

    /** 지자체 운영 중지·종료를 대여 중인 이용자에게 알린다. */
    void requestTenantStopped(
            String causeId, OpenRental rental, AppliedTenantStatus<Boolean> applied, OffsetDateTime validUntil);

    /** 뒤늦게 확정했고 아직 이용 중인 대여를 알린다. 반납 예정 시각까지 유효하다. */
    void requestLateConfirmed(String causeId, String userId, StartedRental rental, OffsetDateTime now);

    /**
     * 반납이 끝났다고 알린다.
     *
     * @param feeAmount 확정 요금. 요금 미확정이면 null
     * @param lockReceivedAt 반납을 확정한 잠금을 처음 받은 시각. 자리를 다시 잡은 대여면 null
     * @param judgedAt 반납 판정을 마친 시각
     */
    void requestReturnDone(
            Notice notice,
            RideEnd end,
            @Nullable Integer feeAmount,
            @Nullable OffsetDateTime lockReceivedAt,
            OffsetDateTime judgedAt);

    /**
     * 반납할 수 없다고 알린다.
     *
     * @param isSessionDiscarded 단말이 세션을 버려 예비 경로로만 풀 수 있는지
     */
    void requestReturnDenied(Notice notice, DenyReason reason, boolean isSessionDiscarded, OffsetDateTime now);

    /** 레버가 덜 잠겼다고 알린다. */
    void requestLockIncomplete(Notice notice, String bikeNo, OffsetDateTime now);

    /**
     * 대여 한 건의 알림.
     *
     * @param causeId 원인 번호. 받는 쪽은 같은 번호의 알림을 한 번만 보낸다
     */
    record Notice(String causeId, String rentalId, String userId, OffsetDateTime validUntil) {}
}
