package com.moduta.prediction.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-PRD-03 재배치 전체 목표 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TruckTargetsPayload {
    private final String tenantId;
    private final String centerId;
    private final String planId;
    private final OffsetDateTime baseAt;
    private final long policySeq;
    private final OffsetDateTime validFrom;
    private final OffsetDateTime validUntil;
    private final List<Station> stations;

    /** 대여소 하나의 트럭 목표. 방향이 'NONE'이면 목표 재고가 null이다. */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class Station {
        private final String stationId;
        private final String direction;
        private final @Nullable Integer truckTargetStock;
    }
}
