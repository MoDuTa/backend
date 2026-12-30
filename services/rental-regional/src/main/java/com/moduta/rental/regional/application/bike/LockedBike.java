package com.moduta.rental.regional.application.bike;

import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.BikeCopy;
import com.moduta.rental.regional.domain.copy.OperationStatus;

/**
 * 자전거의 지금 값. 잠그고 읽었으면({@link BikeLocks#lock}) 이 요청이 끝날 때까지 다른 요청이 바꾸지 못한다.
 *
 * @param hasPending bike가 아직 반영하지 않은 사용 제한 지정이 있는지
 * @param hasPendingInspection 그 가운데 점검을 거는 지정이 있는지(LTE 이상은 뺌)
 */
public record LockedBike(BikeCopy copy, BikeUsage usage, boolean hasPending, boolean hasPendingInspection) {

    /** 지금 대여소의 재고에 세어져 있는지 */
    public boolean isRentable() {
        return usage.status() == UsageStatus.IDLE && canBeRentedWhenIdle();
    }

    /** 대기로 바꾸면 빌릴 수 있는지 */
    public boolean canBeRentedWhenIdle() {
        return copy.isOperable() && !hasPending;
    }

    /** 점검이 걸렸는지. LTE 이상은 대여만 막으므로 점검이 아니다(F-RNT-24 E8). */
    public boolean isInspection() {
        return copy.operationStatus() == OperationStatus.INSPECTION || hasPendingInspection;
    }
}
