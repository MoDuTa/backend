package com.moduta.simulator.domain.device;

import org.jspecify.annotations.Nullable;

/**
 * 도착 위치(F-SIM-03).
 *
 * @param stationId 대여소일 때만
 * @param latitude 좌표({@code POINT})면 반드시, 차량과 정비센터면 넣은 때만. 없으면 마지막 좌표를 쓴다
 */
public record Destination(
        DestinationType type,
        @Nullable String stationId,
        @Nullable Double latitude,
        @Nullable Double longitude) {

    /** 종류에 맞는 값만 있는지. 맞지 않는 값이 함께 오면 잘못 고른 것일 수 있다. */
    public boolean isValid() {
        boolean isStation = type == DestinationType.STATION;
        return isStation == (stationId != null)
                && (latitude == null) == (longitude == null)
                && !(isStation && hasPoint())
                && (type != DestinationType.POINT || hasPoint());
    }

    public boolean hasPoint() {
        return latitude != null;
    }
}
