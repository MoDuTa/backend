package com.moduta.billing.domain.charge;

import java.time.OffsetDateTime;

public interface ChargeRevisionRepositoryCustom {

    /** 같은 대여·차수는 한 행이다(기본 키). 요금 확정 결과를 먼저 넣는다. */
    void insert(ChargeRevision revision, OffsetDateTime receivedAt);
}
