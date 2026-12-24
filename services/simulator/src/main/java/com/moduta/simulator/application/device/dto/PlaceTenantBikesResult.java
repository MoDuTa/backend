package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.PlacementFailure;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-02 가상 자전거 놓기 A1 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PlaceTenantBikesResult {
    private final int placedCount;
    private final int stationCount;
    /** 거치대가 모자라 창고에 남긴 수 */
    private final int remainingCount;

    private final List<PlacementFailure> failures;
}
