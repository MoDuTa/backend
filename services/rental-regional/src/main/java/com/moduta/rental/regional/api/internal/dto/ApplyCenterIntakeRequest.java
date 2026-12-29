package com.moduta.rental.regional.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-35 정비센터 입고 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplyCenterIntakeRequest implements TenantScopedRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String intakeId;

    @NotBlank
    private @Nullable String taskTenantId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String centerId;

    @NotNull
    private @Nullable OffsetDateTime intakeAt;

    /** 작업 지자체가 {@code X-Tenant-ID}와 다르면 컨트롤러 전에 거절된다. */
    @Override
    public @Nullable String getTenantId() {
        return taskTenantId;
    }
}
