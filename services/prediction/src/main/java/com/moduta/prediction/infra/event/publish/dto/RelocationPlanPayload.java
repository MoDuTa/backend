package com.moduta.prediction.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-PRD-02 재배치 전체 계획 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RelocationPlanPayload {
    private final String tenantId;
    private final String centerId;
    private final String planId;
    private final OffsetDateTime baseAt;
    private final long policySeq;
    private final OffsetDateTime validFrom;
    private final OffsetDateTime validUntil;
    private final OffsetDateTime initialTargetUntil;
    private final List<Station> stations;

    /** 대여소 하나의 재고 기준과 초기 목표. 목표가 보류되거나 빠졌으면 방향이 null이고 'NONE'과 다르다. */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class Station {
        private final String stationId;
        private final int minStock;
        private final int optimalStock;
        private final int maxStock;
        private final @Nullable String direction;
        private final @Nullable Integer truckTargetStock;
    }
}
