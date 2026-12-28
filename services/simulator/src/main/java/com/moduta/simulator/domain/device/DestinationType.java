package com.moduta.simulator.domain.device;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 가상 자전거를 옮길 수 있는 곳(F-SIM-03). 좌표로만 준 곳에 도착하면 길 위다(D-SIM-10). */
@Getter
@RequiredArgsConstructor
public enum DestinationType {
    STATION(LocationType.STATION),
    POINT(LocationType.STREET),
    VEHICLE(LocationType.VEHICLE),
    CENTER(LocationType.CENTER);

    private final LocationType locationType;
}
