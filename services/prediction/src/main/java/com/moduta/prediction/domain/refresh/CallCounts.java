package com.moduta.prediction.domain.refresh;

/**
 * 호출이 남긴 대여소 수(ERD 3.23).
 *
 * @param resultStationCount 결과를 저장한 수. 트럭은 방향을 저장한 수
 * @param heldStationCount AI가 보류한 수
 * @param standardStationCount 재고 기준을 저장한 수. 전체 계획만 있다
 * @param planStationCount 방향이 배치·수거인 수. 트럭만 있다
 * @param payStationCount 대여나 반납 지급이 켜진 수. 마일리지만 있다
 */
public record CallCounts(
        int resultStationCount,
        int heldStationCount,
        int standardStationCount,
        int planStationCount,
        int payStationCount) {

    public static final CallCounts NONE = new CallCounts(0, 0, 0, 0, 0);
}
