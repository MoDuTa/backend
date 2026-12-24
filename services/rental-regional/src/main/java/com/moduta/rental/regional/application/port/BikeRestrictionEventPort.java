package com.moduta.rental.regional.application.port;

import java.time.OffsetDateTime;

/** EV-RNT-10 사용 제한 지정·해제 요청 */
public interface BikeRestrictionEventPort {

    /**
     * LTE 이상 지정을 풀어 달라고 요청한다.
     *
     * @param setSeq 해제에 담는 새 지정 순번
     */
    void requestLteFaultClear(String bikeNo, long setSeq, OffsetDateTime requestedAt);
}
