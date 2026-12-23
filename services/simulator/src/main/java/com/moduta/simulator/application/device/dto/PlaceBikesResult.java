package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.PlacementFailure;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-02 가상 자전거 놓기 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PlaceBikesResult {
    private final int placedCount;
    private final List<PlacementFailure> failures;
}
