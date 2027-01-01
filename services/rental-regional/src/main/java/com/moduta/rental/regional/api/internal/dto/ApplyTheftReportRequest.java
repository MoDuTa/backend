package com.moduta.rental.regional.api.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-31 대여자 도난 신고 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplyTheftReportRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String reportId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String rentalId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String reporterId;

    @NotNull
    private @Nullable OffsetDateTime reportedAt;
}
