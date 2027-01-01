package com.moduta.billing.api.internal.dto;

import com.moduta.billing.api.UuidV7;
import com.moduta.common.web.auth.TenantScopedRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-BIL-25 승계 저장 결과 조회 요청. 100개가 넘으면 다른 오류 코드로 답하므로 기능이 센다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class QuerySuccessionResultsRequest implements TenantScopedRequest {

    @NotBlank
    private @Nullable String tenantId;

    @NotEmpty
    private @Nullable List<@NotNull @Pattern(regexp = UuidV7.PATTERN) String> successionRequestIds;
}
