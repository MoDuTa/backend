package com.moduta.rental.regional.api.internal.dto;

import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand.UnlockPath;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-28 잠금 해제 실패 신고 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplyUnlockFailReportRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String reportId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String reporterId;

    @NotNull
    private @Nullable OffsetDateTime reportedAt;

    @NotNull
    private @Nullable TargetType targetType;

    @Size(max = 40)
    private @Nullable String rentRequestId;

    @Size(max = 40)
    private @Nullable String rentalId;

    private @Nullable UnlockPath unlockPath;

    @Size(max = 500)
    private @Nullable String content;

    @DecimalMin("-90")
    @DecimalMax("90")
    private @Nullable BigDecimal latitude;

    @DecimalMin("-180")
    @DecimalMax("180")
    private @Nullable BigDecimal longitude;

    /** 대상 종류에 맞는 번호가 있어야 한다. 다른 번호가 함께 온 것만으로는 신고를 거절하지 않는다. */
    @AssertTrue
    public boolean isTargetGiven() {
        @Nullable String targetId = targetType == TargetType.RENTAL ? rentalId : rentRequestId;
        return targetId != null && !targetId.isBlank();
    }

    /** 위치는 위도와 경도가 함께 있어야 한다. */
    @AssertTrue
    public boolean isPositionPaired() {
        return (latitude == null) == (longitude == null);
    }
}
