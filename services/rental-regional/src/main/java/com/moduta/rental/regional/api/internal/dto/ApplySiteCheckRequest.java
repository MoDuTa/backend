package com.moduta.rental.regional.api.internal.dto;

import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand.SiteResult;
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

/** API-RNT-33 미발견·위치 정정 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplySiteCheckRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String reportId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String decisionId;

    @NotNull
    private @Nullable SiteResult siteResult;

    @Pattern(regexp = "(?sU).*\\S.*")
    @Size(max = 40)
    private @Nullable String stationId;

    @NotNull
    private @Nullable OffsetDateTime checkedAt;

    /** 위치 정정이면 정정할 대여소가 있어야 한다. */
    @AssertTrue
    public boolean isStationGiven() {
        return siteResult != SiteResult.RELOCATED || stationId != null;
    }
}
