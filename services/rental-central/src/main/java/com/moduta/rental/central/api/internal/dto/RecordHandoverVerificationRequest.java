package com.moduta.rental.central.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.rental.central.api.NumberPattern;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-53 인수 검증 기록 요청. 원본의 요약을 500건(안)씩 나눠 보낸다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecordHandoverVerificationRequest {

    private static final int NANOS_PER_MICRO = 1000;

    @NotNull
    @PositiveOrZero
    private @Nullable Long endAppliedNo;

    @NotNull
    @Positive
    private @Nullable Integer verifyRound;

    @NotNull
    private @Nullable OffsetDateTime baseAt;

    @NotNull
    @PositiveOrZero
    private @Nullable Integer sourceCount;

    @NotNull
    @Size(max = 500)
    private @Nullable List<@NotNull @Valid Source> sourceDigest;

    @NotNull
    @JsonProperty("isLastChunk")
    private @Nullable Boolean lastChunk;

    @NotNull
    @Pattern(regexp = NumberPattern.USER_ID)
    private @Nullable String verifiedBy;

    /** 더 자세한 시각은 저장하면서 바뀌어, 다시 온 요청을 다른 원본으로 보게 된다. */
    @AssertTrue
    boolean isBaseAtStorable() {
        return baseAt == null || baseAt.getNano() % NANOS_PER_MICRO == 0;
    }

    /** 원본이 0건일 때만 빈 배열을 마지막 묶음으로 한 번 보낸다. */
    @AssertTrue
    boolean isDigestMatchingCount() {
        if (sourceDigest == null || sourceCount == null || lastChunk == null) {
            return true;
        }
        return sourceCount == 0 ? sourceDigest.isEmpty() && lastChunk : !sourceDigest.isEmpty();
    }

    /** 원본 한 건의 번호와 최종 차수 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Source {

        @NotNull
        @Pattern(regexp = NumberPattern.RENT_REQUEST_ID)
        private @Nullable String rideId;

        @NotNull
        @PositiveOrZero
        private @Nullable Integer feeRevision;
    }
}
