package com.moduta.fieldops.application.operation.dto;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-13 센터별 운행 현황 결과. */
public final class OperationStatusResult {
    private OperationStatusResult() {}

    public record Station(
            String stationId,
            int remainingDeployQty,
            int remainingCollectQty,
            boolean isWorking,
            boolean isArrivalProtected,
            @Nullable OffsetDateTime nextEtaAt) {}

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

    public record Snapshot(String tenantId, List<Center> centers) {}
}
