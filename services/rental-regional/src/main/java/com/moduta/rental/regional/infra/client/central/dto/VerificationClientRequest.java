package com.moduta.rental.regional.infra.client.central.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-53 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class VerificationClientRequest {
    private final long endAppliedNo;
    private final int verifyRound;
    private final OffsetDateTime baseAt;
    private final int sourceCount;
    private final List<Source> sourceDigest;

    @JsonProperty("isLastChunk")
    private final boolean lastChunk;

    private final String verifiedBy;

    /** 원본 한 건의 번호와 최종 차수 */
    public record Source(String rideId, int feeRevision) {}
}
