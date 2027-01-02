package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.bike.PendingRestriction;
import com.moduta.rental.regional.domain.bike.UsageRestriction;
import java.time.OffsetDateTime;

/** EV-RNT-10 사용 제한 지정·해제 요청 */
public interface BikeRestrictionEventPort {

    /** 사용 제한을 지정해 달라고 요청한다. 신고·발견 시각은 {@code restriction}에 있다. */
    void requestSet(UsageRestriction restriction, OffsetDateTime requestedAt);

    /** 반영되지 않은 지정이나 해제를 처음과 같은 순번과 발생 시각으로 다시 보낸다. */
    void requestAgain(PendingRestriction restriction, OffsetDateTime resentAt);

    /**
     * LTE 이상 지정을 풀어 달라고 요청한다.
     *
     * @param setSeq 해제에 담는 새 지정 순번
     */
    void requestLteFaultClear(String bikeNo, long setSeq, OffsetDateTime requestedAt);

    /**
     * 미회수로 바뀌면서 건 점검을 풀어 달라고 요청한다.
     *
     * @param setSeq 해제에 담는 새 지정 순번
     * @param basisId 지정할 때의 근거 번호
     */
    void requestUnrecoveredClear(String bikeNo, long setSeq, String basisId, OffsetDateTime requestedAt);
}
