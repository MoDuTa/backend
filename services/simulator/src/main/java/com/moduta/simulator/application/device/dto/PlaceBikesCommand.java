package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.PlaceType;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-02 가상 자전거 놓기. 자전거 목록과 놓을 곳. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PlaceBikesCommand {
    private final String operatorId;
    private final List<String> bikeNos;
    private final PlaceType placeType;
    private final @Nullable String stationId;
    private final @Nullable Double latitude;
    private final @Nullable Double longitude;
}
