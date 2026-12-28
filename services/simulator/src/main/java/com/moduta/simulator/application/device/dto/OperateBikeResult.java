package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.LocationType;
import com.moduta.simulator.domain.device.LockOutcome;
import com.moduta.simulator.domain.device.LockState;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-03 가상 자전거 옮기기·잠그기의 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OperateBikeResult {
    private final String bikeNo;
    private final LocationType locationType;
    private final @Nullable String stationId;
    private final @Nullable OffsetDateTime arriveAt;
    private final LockState lockState;
    /** 옮기기만 했거나 멈췄으면 null */
    private final @Nullable LockOutcome lockOutcome;

    private final @Nullable String ownBeaconId;
    private final @Nullable String otherBeaconTenantId;
    private final @Nullable String otherBeaconId;
}
