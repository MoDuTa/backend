package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-33 미발견·위치 정정 반영 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplySiteCheckResponse {
    private final String decisionId;
    private final String result;
    private final @Nullable String rejectCode;

    /** 확정한 결과인지. 다시 결정하면 새 번호로 오므로 언제나 참이다 */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final @Nullable BikeStateResponse bike;

    /** 처리한 뒤의 자전거 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class BikeStateResponse {
        private final String bikeNo;
        private final String usageStatus;
        private final @Nullable String unrecoveredReason;
        private final @Nullable String currentStationId;
        private final OffsetDateTime changedAt;
    }
}
