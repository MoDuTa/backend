package com.moduta.billing.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-21 이용권 사용 표시 요청. 지자체는 부른 지역과 대조한다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MarkPassUsageRequest implements TenantScopedRequest {

    @NotBlank
    @Size(max = 40)
    private @Nullable String rentRequestId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String userId;

    @NotBlank
    private @Nullable String tenantId;

    @NotBlank
    @Size(max = 40)
    private @Nullable String passId;
}
