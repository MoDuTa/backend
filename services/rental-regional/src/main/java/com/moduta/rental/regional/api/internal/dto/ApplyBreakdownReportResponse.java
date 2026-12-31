package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-32 고장 신고 반영 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyBreakdownReportResponse {
    private final String reportId;
    private final String result;
    private final @Nullable String rejectCode;

    /** 확정한 결과인지. 언제나 참이다 */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final @Nullable Long setSeq;
}
