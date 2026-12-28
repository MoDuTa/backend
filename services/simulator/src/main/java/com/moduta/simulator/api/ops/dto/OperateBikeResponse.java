package com.moduta.simulator.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-05 가상 자전거 옮기기·잠그기 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OperateBikeResponse {
    private final String bikeNo;
    private final String locationType;
    private final @Nullable String stationId;
    private final @Nullable OffsetDateTime arriveAt;
    private final String lockState;
    private final @Nullable String lockOutcome;
    private final @Nullable String ownBeaconId;
    private final @Nullable String otherBeaconTenantId;
    private final @Nullable String otherBeaconId;
}
