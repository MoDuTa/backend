package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-36 회수 실패 신고 반영 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyRecoveryFailureResponse {
    private final String failureReportId;
    private final String result;
    private final @Nullable String rejectCode;

    /** 확정한 결과인지. 거짓이면 같은 번호로 다시 부를 수 있다. */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final @Nullable String usageStatus;
    private final @Nullable String unrecoveredReason;
    private final @Nullable String currentStationId;
    private final @Nullable Boolean isLongUnrecovered;
}
