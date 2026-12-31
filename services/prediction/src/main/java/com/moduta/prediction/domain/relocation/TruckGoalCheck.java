package com.moduta.prediction.domain.relocation;

import com.moduta.prediction.domain.refresh.ReasonCodes;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import java.util.Optional;

/** 트럭 목표 하나의 값을 확인한다. 재고 기준의 범위 안인지는 확인하지 않는다(D-PRD-07). */
final class TruckGoalCheck {

    private TruckGoalCheck() {}

    /** 값이 규칙에 어긋나면 비어 있다. */
    static Optional<TruckGoal> check(StationAnswer<TruckValue> row) {
        TruckValue value = row.value();
        String policy = row.policy();
        String version = row.version();
        if (value == null || policy == null || version == null) {
            return Optional.empty();
        }
        Integer stock = value.truckTargetStock();
        return Direction.fromAi(value.truckAction())
                .filter(direction -> (direction == Direction.NONE) == (stock == null))
                .filter(direction -> stock == null || stock >= 0)
                .map(direction -> new TruckGoal(
                        row.stationId(),
                        direction,
                        stock,
                        policy,
                        version,
                        ReasonCodes.cut(row.reason()),
                        value.interventionPercent()));
    }
}
