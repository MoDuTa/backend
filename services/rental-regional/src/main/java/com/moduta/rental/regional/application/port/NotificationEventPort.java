package com.moduta.rental.regional.application.port;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.rental.regional.domain.lock.DenyReason;
import com.moduta.rental.regional.domain.outage.CommOutage;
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

    /** 반납 예정 시각이 다가왔다고 알린다. */
    void requestDueSoon(Notice notice, OffsetDateTime dueAt, OffsetDateTime now);

    /**
     * 연체가 시작됐다고 알린다.
     *
     * @param theftConvertAt 도난 전환 예정 시각. 도난 보류 중이면 null
     */
    void requestOverdueStarted(
            Notice notice, OffsetDateTime dueAt, @Nullable OffsetDateTime theftConvertAt, OffsetDateTime now);

    /** 곧 도난 전환된다고 알린다. */
    void requestTheftSoon(Notice notice, OffsetDateTime theftConvertAt, OffsetDateTime now);

    /**
     * 도난 전환으로 대여가 끝났다고 알린다.
     *
     * @param feeAmount 확정 요금. 요금 미확정이면 null
     * @param reportableUntil 이 대여를 신고할 수 있는 마지막 시각
     */
    void requestTheftConverted(
            Notice notice,
            RideEnd end,
            @Nullable Integer feeAmount,
            OffsetDateTime reportableUntil,
            OffsetDateTime now);

    /** 결과를 모르는 대여 요청을 관리자가 확인하고 있다고 알린다. 알림의 대여 번호는 대여 요청 번호다. */
    void requestAdminChecking(Notice notice, String bikeNo, OffsetDateTime now);

    /** 지자체 통신 장애가 시작됐다고 그 지자체의 관리자에게 알린다. 알림의 업무 번호는 장애 번호다. */
    void requestCommOutage(String causeId, CommOutage outage, OffsetDateTime validUntil, OffsetDateTime now);

    /**
     * 대여나 대여 요청 한 건의 알림.
     *
     * @param causeId 원인 번호. 받는 쪽은 같은 번호의 알림을 한 번만 보낸다
     */
    record Notice(String causeId, String rentalId, String userId, OffsetDateTime validUntil) {}
}
