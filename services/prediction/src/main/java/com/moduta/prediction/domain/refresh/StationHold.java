package com.moduta.prediction.domain.refresh;

import org.jspecify.annotations.Nullable;

/** AI가 결과를 보류한 대여소와 그 사유(ERD 3.24). */
public record StationHold(String stationId, String reason) {

    public static StationHold of(String stationId, @Nullable String reason) {
        String code = ReasonCodes.cut(reason);
        return new StationHold(stationId, code == null ? "NO_REASON" : code);
    }
}
