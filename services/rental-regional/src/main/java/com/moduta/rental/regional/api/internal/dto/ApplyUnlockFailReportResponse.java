package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-28 잠금 해제 실패 신고 반영 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyUnlockFailReportResponse {

    private final String reportId;
    private final String result;
    private final @Nullable String rejectCode;

    /** 확정한 결과인지. 같은 신고는 다시 판정하지 않으므로 언제나 참이다 */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final @Nullable String existingReportId;
    private final @Nullable String bikeNo;
    /** 자리를 비워 다른 자전거를 빌릴 수 있는지 */
    private final boolean canRentOther;

    @JsonProperty("isTheftHold")
    private final boolean theftHold;

    /** 자리 비우기 한도에 걸려 비우지 않았는지 */
    @JsonProperty("isReleaseLimited")
    private final boolean releaseLimited;

    /** 신고할 때 대여 중이었는지 */
    @JsonProperty("isRidingAtReport")
    private final boolean ridingAtReport;
}
