package com.moduta.rental.regional.api.internal.dto;

import com.moduta.rental.regional.domain.report.Resolution;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-30 신고 처리 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ResolveUserReportRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String decisionId;

    @NotNull
    private @Nullable Resolution resolution;

    @Pattern(regexp = "(?sU).*\\S.*")
    @Size(max = 40)
    private @Nullable String returnStationId;

    private @Nullable OffsetDateTime checkedAt;

    @NotBlank
    @Size(max = 40)
    private @Nullable String handlerId;

    /** 반납 보정이면 반납 대여소가 있어야 한다. */
    @AssertTrue
    public boolean isStationGiven() {
        return resolution != Resolution.RETURN_FIX || returnStationId != null;
    }

    /** 현장 확인 시각은 반납 보정에만 쓴다. */
    @AssertTrue
    public boolean isCheckedAtAllowed() {
        return resolution == Resolution.RETURN_FIX || checkedAt == null;
    }
}
