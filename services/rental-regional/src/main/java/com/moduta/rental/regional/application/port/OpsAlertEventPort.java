package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.copy.CopyTarget;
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
}
