package com.moduta.rental.regional.api.internal.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-29 반납 확인 실패 신고 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplyReturnFailReportRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String reportId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String reporterId;

    @NotNull
    private @Nullable OffsetDateTime reportedAt;

    @NotBlank
    @Size(max = 40)
    private @Nullable String rentalId;

    @Pattern(regexp = "(?sU).*\\S.*")
    @Size(max = 40)
    private @Nullable String lockedStationId;

    @NotNull
    @DecimalMin("-90")
    @DecimalMax("90")
    private @Nullable BigDecimal latitude;

    @NotNull
    @DecimalMin("-180")
    @DecimalMax("180")
    private @Nullable BigDecimal longitude;

    /** 틀린 증거를 400으로 거절하면 report가 신고까지 닫으므로 형식을 검증하지 않는다. 기능이 증거만 버린다. */
    private @Nullable EvidenceRequest sessionEndEvidence;

    @Size(max = 500)
    private @Nullable String content;

    /** 시민 앱이 단말에서 받은 값 그대로 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class EvidenceRequest {

        private @Nullable String signedPayload;
        private @Nullable String signature;
    }
}
