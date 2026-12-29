package com.moduta.rental.regional.domain.copy;

/** 자전거 사본의 지금 값. */
public record BikeCopy(long version, OperationStatus operationStatus, boolean hasPublicKey) {

    /** 운영 중이고 단말 공개키가 있는지. {@link BikeSnapshot#isOperable()}와 같은 기준이다 */
    public boolean isOperable() {
        return operationStatus == OperationStatus.ACTIVE && hasPublicKey;
    }
}
