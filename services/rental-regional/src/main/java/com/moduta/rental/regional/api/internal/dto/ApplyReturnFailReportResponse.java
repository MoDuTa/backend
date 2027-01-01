package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-29 반납 확인 실패 신고 반영 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyReturnFailReportResponse {

    private final String reportId;
    private final String result;
    private final @Nullable String rejectCode;

    /** 확정한 결과인지. 같은 신고는 다시 판정하지 않으므로 언제나 참이다 */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final @Nullable String existingReportId;
    private final @Nullable String bikeNo;

    @JsonProperty("isTheftHold")
    private final boolean theftHold;

    /** 신고할 때 대여 중이었는지 */
    @JsonProperty("isRidingAtReport")
    private final boolean ridingAtReport;
}
