package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-03 가상 자전거 옮기기·잠그기. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OperateBikeCommand {
    private final String operatorId;
    private final String bikeNo;
    private final BikeOperation operation;
    /** 옮길 때만 */
    private final @Nullable Destination destination;
    /** 옮길 때만. 없거나 0이면 바로 도착한다. */
    private final @Nullable Integer travelSeconds;
}
