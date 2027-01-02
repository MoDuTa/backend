package com.moduta.billing.domain.charge;

public interface RentalChargeRepositoryCustom {

    /** 대여마다 한 행이다(기본 키). */
    void insert(RentalCharge charge);

    /** 회원 번호가 비어 온 대여로 표시한다. 다른 지자체의 이벤트거나 이미 표시했으면 0. 되돌리지 않는다(D-BIL-60) */
    int markUserWithdrawnIfNotMarked(String rentalId, String tenantId);

    /** 정정한 차수의 요금으로 바꾼다. 이미 그 차수나 더 큰 차수를 반영했으면 0 */
    int correctIfNewer(ChargeRevision revision);

    /** 탈퇴가 확정된 회원의 대여인지. 정정과 차액 환불을 알리지 않는다(D-BIL-60) */
    boolean isOfWithdrawnUser(String rentalId);
}
