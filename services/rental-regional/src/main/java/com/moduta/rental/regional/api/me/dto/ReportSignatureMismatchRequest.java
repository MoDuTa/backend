package com.moduta.rental.regional.api.me.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-05 서명 불일치 보고 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportSignatureMismatchRequest {

    private static final int MAX_CANDIDATES = 20;

    @NotNull
    @Pattern(regexp = "[0-9]{3}-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    private @Nullable String rentRequestId;

    /** 후보 수와 {@code candidates}의 건수가 같은지는 컨트롤러가 본다. */
    @NotNull
    private @Nullable Integer candidateCount;

    @Size(min = 1, max = MAX_CANDIDATES)
    @JsonSetter(nulls = Nulls.SKIP)
    private List<@NotNull @Valid Candidate> candidates = List.of();

    /** 같은 식별번호를 광고한 기기 하나 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Candidate {

        @NotNull
        @Min(-127)
        @Max(20)
        private @Nullable Integer rssi;

        /** 응답이 없었으면 비어 있다. */
        @Valid
        private @Nullable SignedTextRequest lastResponse;
    }
}
