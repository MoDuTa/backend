package com.moduta.rental.central.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-55 인수 검증 결과 조회 응답. 검증 기록이 없으면 지자체 번호와 {@code isSwitched}만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetHandoverVerificationResponse {
    private final String prevTenantId;

    @JsonProperty("isSwitched")
    private final boolean switched;

    private final @Nullable Long endAppliedNo;
    private final @Nullable Integer verifyRound;

    @JsonProperty("isPassed")
    private final @Nullable Boolean passed;

    private final @Nullable OffsetDateTime verifiedAt;
    private final @Nullable Integer sourceCount;
    private final @Nullable Integer receivedCount;
    private final @Nullable Integer missingCount;
    private final @Nullable Integer mismatchCount;
    private final @Nullable OffsetDateTime switchedAt;
    private final @Nullable OffsetDateTime invalidatedAt;
    private final @Nullable HandoverQueryResultsResponse queryResults;
    private final @Nullable Boolean hasLinkedRides;
    private final @Nullable Boolean hasViewableRides;
}
