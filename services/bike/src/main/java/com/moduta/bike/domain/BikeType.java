package com.moduta.bike.domain;

import static com.moduta.bike.domain.BikeError.BIK_INVALID_BIKE_TYPE;

import com.moduta.common.core.error.BusinessException;
import org.jspecify.annotations.Nullable;

/** F-BIK-01·02 자전거 종류의 입력 표기와 저장 코드. */
public enum BikeType {
    STANDARD,
    ELECTRIC;

    public static BikeType fromInput(@Nullable String input) {
        if (input == null) throw new BusinessException(BIK_INVALID_BIKE_TYPE);
        return switch (input.strip()) {
            case "일반", "일반형" -> STANDARD;
            case "전기", "전기형" -> ELECTRIC;
            default -> throw new BusinessException(BIK_INVALID_BIKE_TYPE);
        };
    }
}
