package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-31 대여자 도난 신고 반영 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyTheftReportResponse {

    private final String reportId;
    private final String result;
    private final @Nullable String rejectCode;

    /** 확정한 결과인지. 같은 신고는 다시 판정하지 않으므로 언제나 참이다 */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final @Nullable RentalStateResponse rental;
    private final @Nullable FeeStateResponse fee;
    private final @Nullable BikeStateResponse bike;

    /** 지금 대여 상태 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class RentalStateResponse {

        private final String rentalId;
        private final String status;
        private final @Nullable String endReason;
        private final @Nullable OffsetDateTime endedAt;
    }

    /** 가장 큰 차수의 요금 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class FeeStateResponse {

        private final int feeRevision;
        private final int feeAmount;
    }

    /** 그 대여의 자전거 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class BikeStateResponse {

        private final String bikeNo;
        private final String usageStatus;
        private final @Nullable String unrecoveredReason;
    }
}
