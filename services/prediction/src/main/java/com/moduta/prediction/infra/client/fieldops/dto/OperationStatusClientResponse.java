package com.moduta.prediction.infra.client.fieldops.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-FOP-40 응답. 쓰는 필드만 둔다. 값이 비어 있는 센터도 읽어 그 센터만 뺀다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OperationStatusClientResponse {
    private @Nullable String tenantId;
    private @Nullable List<@Nullable Center> centers;

    /** 센터 하나의 현황 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Center {
        private @Nullable String centerId;
        private @Nullable OffsetDateTime statusAt;
        private @Nullable Long planVersion;
        private @Nullable Integer workingTruckCount;
        private @Nullable Integer manualRecoveryTruckCount;
        private @Nullable Integer normalLoad;
        private @Nullable Integer brokenLoad;
        private @Nullable Integer freeCapacity;
        private @Nullable List<@Nullable Station> stations;
    }

    /** 센터가 담당하는 대여소의 남은 작업 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Station {
        private @Nullable String stationId;
        private @Nullable Integer remainingDeployQty;
        private @Nullable Integer remainingCollectQty;

        @JsonProperty("isWorking")
        private @Nullable Boolean isWorking;

        @JsonProperty("isArrivalProtected")
        private @Nullable Boolean isArrivalProtected;

        private @Nullable OffsetDateTime nextEtaAt;
    }
}
