package com.moduta.prediction.domain.ops;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** field-ops가 답한 센터 하나(API-FOP-40). 값을 확인하기 전이라 무엇이든 비어 있을 수 있다. */
public record OpsCenterReport(
        @Nullable String centerId,
        @Nullable OffsetDateTime statusAt,
        @Nullable Long fieldopsPlanVersion,
        @Nullable Integer activeVehicleCount,
        @Nullable Integer manualRecoveryVehicleCount,
        @Nullable Integer normalLoad,
        @Nullable Integer brokenLoad,
        @Nullable Integer freeCapacity,
        @Nullable List<? extends @Nullable Station> stations) {

    /** 센터가 담당하는 대여소의 남은 작업 */
    public record Station(
            @Nullable String stationId,
            @Nullable Integer pendingDeployQty,
            @Nullable Integer pendingCollectQty,
            @Nullable Boolean isWorking,
            @Nullable Boolean isArrivalProtected,
            @Nullable OffsetDateTime nextArrivalAt) {}
}
