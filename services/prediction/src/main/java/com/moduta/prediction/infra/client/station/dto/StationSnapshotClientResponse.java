package com.moduta.prediction.infra.client.station.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-STN-16 응답 한 줄. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StationSnapshotClientResponse {
    private @Nullable String tenantId;
    private @Nullable String stationId;
    private @Nullable Long stationVersion;
    private @Nullable String stationName;
    private @Nullable OffsetDateTime changedAt;
    private @Nullable BigDecimal latitude;
    private @Nullable BigDecimal longitude;
    private @Nullable Integer rackCount;
    private @Nullable String status;
}
