package com.moduta.simulator.domain.device;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 가상 자전거를 놓을 수 있는 곳(F-SIM-02). */
@Getter
@RequiredArgsConstructor
public enum PlaceType {
    STATION(LocationType.STATION),
    CENTER(LocationType.CENTER),
    WAREHOUSE(LocationType.WAREHOUSE);

    private final LocationType locationType;
}
