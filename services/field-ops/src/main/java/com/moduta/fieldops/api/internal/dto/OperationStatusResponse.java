package com.moduta.fieldops.api.internal.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/** F-FOP-13 운행 현황 내부 API 응답. */
public final class OperationStatusResponse {
    private OperationStatusResponse() {}

    @Builder
    public record Station(
            String stationId,
            int remainingDeployQty,
            int remainingCollectQty,
            boolean isWorking,
            boolean isArrivalProtected,
            @Nullable OffsetDateTime nextEtaAt) {}

    @Builder
    public record Center(
            String centerId,
            OffsetDateTime statusAt,
            long planVersion,
            int workingTruckCount,
            int manualRecoveryTruckCount,
            int normalLoad,
            int brokenLoad,
            int freeCapacity,
            List<Station> stations) {}

    @Builder
    public record Snapshot(String tenantId, List<Center> centers) {}
}
