package com.moduta.simulator.infra.event.consume.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-BIK-01 자전거 자산 변경. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BikeAssetChangedPayload {
    private @Nullable String bikeNo;
    private @Nullable String tenantId;
    private long bikeVersion;
    private @Nullable String currentPublicKey;
}
