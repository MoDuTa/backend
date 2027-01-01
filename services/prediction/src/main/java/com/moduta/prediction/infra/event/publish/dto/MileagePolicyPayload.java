package com.moduta.prediction.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-PRD-01 마일리지 정책 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MileagePolicyPayload {
    private final String tenantId;
    private final OffsetDateTime baseAt;
    private final long policySeq;
    private final OffsetDateTime validFrom;
    private final OffsetDateTime validUntil;
    private final List<Station> stations;

    /** 대여소 하나의 정책. 보류면 지급 여부와 금액이 모두 null이고 키는 남긴다. */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class Station {
        private final String stationId;

        /** {@code boolean}이면 접근자가 {@code isHeld()}가 되어 {@code held}라는 필드가 하나 더 나간다. */
        @JsonProperty("isHeld")
        private final Boolean isHeld;

        @JsonProperty("isRentPaid")
        private final @Nullable Boolean isRentPaid;

        private final @Nullable Integer rentAmount;

        @JsonProperty("isReturnPaid")
        private final @Nullable Boolean isReturnPaid;

        private final @Nullable Integer returnAmount;
    }
}
