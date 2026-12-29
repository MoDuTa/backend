package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-37 작업 중 고장 발견 반영 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyFieldFaultResponse {
    private final String scanId;
    private final String result;
    private final @Nullable String rejectCode;

    /** 확정한 결과인지. 거짓이면 같은 번호로 다시 부를 수 있다. */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final @Nullable Long setSeq;
}
