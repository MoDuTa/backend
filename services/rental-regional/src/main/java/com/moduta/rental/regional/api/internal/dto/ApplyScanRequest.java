package com.moduta.rental.regional.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import com.moduta.rental.regional.application.field.dto.ScanType;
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

/** API-RNT-34 스캔 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplyScanRequest implements TenantScopedRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String scanId;

    @NotNull
    private @Nullable ScanType scanType;

    @Pattern(regexp = "(?sU).*\\S.*")
    @Size(max = 40)
    private @Nullable String taskId;

    @NotBlank
    private @Nullable String taskTenantId;

    @Pattern(regexp = "(?sU).*\\S.*")
    @Size(max = 40)
    private @Nullable String stationId;

    @Pattern(regexp = "(?sU).*\\S.*")
    @Size(max = 40)
    private @Nullable String centerId;

    @NotNull
    private @Nullable OffsetDateTime scannedAt;

    /** 작업 지자체가 {@code X-Tenant-ID}와 다르면 컨트롤러 전에 거절된다. */
    @Override
    public @Nullable String getTenantId() {
        return taskTenantId;
    }

    /** 수거와 거치에는 대여소가, 센터 상차와 하차에는 정비센터가 있어야 한다. */
    @AssertTrue
    public boolean isPlaceGiven() {
        if (scanType == null) {
            return true;
        }
        return switch (scanType) {
            case COLLECT, DOCK -> stationId != null;
            case CENTER_LOAD, CENTER_UNLOAD -> centerId != null;
            case RECOVER -> true;
        };
    }
}
