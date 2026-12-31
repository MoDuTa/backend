package com.moduta.rental.regional.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-37 작업 중 고장 발견 반영 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplyFieldFaultRequest implements TenantScopedRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String scanId;

    @Pattern(regexp = "(?sU).*\\S.*")
    @Size(max = 40)
    private @Nullable String taskId;

    @NotBlank
    private @Nullable String taskTenantId;

    @NotBlank
    @Size(max = 500)
    private @Nullable String faultContent;

    @NotNull
    private @Nullable OffsetDateTime foundAt;

    /** 작업 지자체가 {@code X-Tenant-ID}와 다르면 컨트롤러 전에 거절된다. */
    @Override
    public @Nullable String getTenantId() {
        return taskTenantId;
    }
}
