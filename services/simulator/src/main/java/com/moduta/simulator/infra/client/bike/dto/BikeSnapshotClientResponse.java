package com.moduta.simulator.infra.client.bike.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIK-17 응답 한 줄. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BikeSnapshotClientResponse {
    private @Nullable String bikeNo;
    private @Nullable String tenantId;
    private long bikeVersion;
    private @Nullable String currentPublicKey;
}
