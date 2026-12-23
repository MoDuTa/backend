package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.copy.CopyTarget;
import java.time.OffsetDateTime;

/** EV-COM-01 운영 경보 요청 */
public interface OpsAlertEventPort {

    /**
     * 사본 대조에서 바뀐 건수가 지나치게 많다고 알린다.
     *
     * @param startedAt 그 대조를 시작한 시각. 같은 대조의 경보는 한 번이다
     */
    void requestCopyDiffLarge(
            CopyTarget target, int changedCount, int totalCount, OffsetDateTime startedAt, OffsetDateTime now);
}
