package com.moduta.rental.central.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-53 인수 검증 기록 응답. 마지막 묶음 전에는 차수와 원본 건수만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RecordHandoverVerificationResponse {
    private final int verifyRound;
    private final int sourceCount;
    private final @Nullable Integer receivedCount;
    private final @Nullable Integer missingCount;
    private final @Nullable Integer mismatchCount;
    /** 이미 확정한 차수로 다시 온 요청이면 없다 */
    private final @Nullable List<String> missingIds;

    private final @Nullable List<String> mismatchIds;
    private final @Nullable HandoverQueryResultsResponse queryResults;

    @JsonProperty("isPassed")
    private final @Nullable Boolean passed;

    private final @Nullable OffsetDateTime verifiedAt;
}
