package com.moduta.billing.domain.charge;

public interface RentalChargeRepositoryCustom {

    /** 대여마다 한 행이다(기본 키). */
    void insert(RentalCharge charge);

    /** 회원 번호가 비어 온 대여로 표시한다. 다른 지자체의 이벤트거나 이미 표시했으면 0. 되돌리지 않는다(D-BIL-60) */
    int markUserWithdrawnIfNotMarked(String rentalId, String tenantId);
}
