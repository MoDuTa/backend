package com.moduta.billing.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-21 이용권 사용 표시 요청. 지자체와 대여 요청 번호의 앞 3자리는 부른 지역과 대조한다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MarkPassUsageRequest implements TenantScopedRequest {

    /** '지자체 번호-UUIDv7' 40자(Rent D-RNT-68) */
    private static final String RENT_REQUEST_ID =
            "[0-9]{3}-[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";

    @NotBlank
    @Pattern(regexp = RENT_REQUEST_ID)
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
