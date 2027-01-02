package com.moduta.billing.domain.charge;

import java.time.OffsetDateTime;

public interface ChargeRevisionRepositoryCustom {

    /** 같은 대여·차수는 한 행이다(기본 키). 요금 확정 결과를 먼저 넣는다. */
    void insert(ChargeRevision revision, OffsetDateTime receivedAt);

    /** 더 큰 차수가 와서 보관한 정정을 반영하지 않고 끝낸다. 보관한 것이 없으면 0 */
    int supersedeIfHeld(String rentalId, long newRevision);

    /** 보관한 정정을 반영 완료나 최종 거절로 끝낸다. 보관 중이 아니면 0 */
    int closeIfHeld(ChargeRevision closed);
}
