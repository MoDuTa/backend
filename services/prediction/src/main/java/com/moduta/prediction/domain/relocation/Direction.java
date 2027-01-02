package com.moduta.prediction.domain.relocation;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** 트럭 목표의 방향 */
public enum Direction {
    DEPLOY,
    COLLECT,
    /** 작업이 없음을 AI가 확인한 것이다. 보류나 누락과 다르다 */
    NONE;

    /** AI의 코드를 우리 코드로 바꾼다. 모르는 코드면 비어 있다. */
    public static Optional<Direction> fromAi(@Nullable String truckAction) {
        if (truckAction == null) {
            return Optional.empty();
        }
        return switch (truckAction) {
            case "DELIVERY" -> Optional.of(DEPLOY);
            case "PICKUP" -> Optional.of(COLLECT);
            case "NONE" -> Optional.of(NONE);
            default -> Optional.empty();
        };
    }
}
