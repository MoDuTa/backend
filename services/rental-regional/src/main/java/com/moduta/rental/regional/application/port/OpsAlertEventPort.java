package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.bike.PendingRestriction;
import com.moduta.rental.regional.domain.copy.CopyTarget;
import com.moduta.rental.regional.domain.outage.CommOutage;
import java.time.OffsetDateTime;

/** EV-COM-01 운영 경보 요청 */
public interface OpsAlertEventPort {

    /**
     * 사본 대조에서 원본과 다른 건수가 지나치게 많다고 알린다.
     *
     * @param staleCount 사본에 없거나 버전이 낮아 바꿀 건수
     * @param startedAt 그 대조를 처음 시작한 시각. 같은 시각의 경보는 받는 쪽이 한 번만 보낸다
     */
    void requestCopyDiffLarge(
            CopyTarget target, int staleCount, int totalCount, OffsetDateTime startedAt, OffsetDateTime now);

    /**
     * 사본 대조를 오래 끝내지 못했다고 알린다.
     *
     * @param failedSince 끝내지 못하기 시작한 시각. 같은 시각의 경보는 받는 쪽이 한 번만 보낸다
     */
    void requestCopySyncFailed(CopyTarget target, OffsetDateTime failedSince, OffsetDateTime now);

    /**
     * 요금 반영이 늦거나 많이 밀렸다고 알린다. 대여마다가 아니라 한 건으로 묶는다(D-RNT-231).
     *
     * @param pendingCount 확정 뒤 10분이 지난 반영 전 대여 수
     * @param oldestConfirmedAt 그 가운데 가장 먼저 확정한 시각
     */
    void requestFeeApplyDelay(int pendingCount, OffsetDateTime oldestConfirmedAt, OffsetDateTime now);

    /** 지자체 통신 장애가 시작됐다고 알린다. */
    void requestCommOutage(CommOutage outage, OffsetDateTime now);

    /** 사용 제한 지정이나 해제를 bike가 오래 반영하지 않는다고 알린다. */
    void requestBikeApplyDelay(PendingRestriction restriction, OffsetDateTime now);
}
