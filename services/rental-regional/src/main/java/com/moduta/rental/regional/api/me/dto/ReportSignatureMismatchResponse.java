package com.moduta.rental.regional.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-05 서명 불일치 보고 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReportSignatureMismatchResponse {

    private final String reportId;
    private final String recheckResult;

    @JsonProperty("isCounted")
    private final boolean counted;
}
