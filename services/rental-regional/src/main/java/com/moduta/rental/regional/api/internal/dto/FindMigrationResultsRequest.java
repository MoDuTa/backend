package com.moduta.rental.regional.api.internal.dto;

import com.moduta.common.web.auth.TenantScopedRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-45 이관 대여 저장 결과 조회 요청. 100개가 넘으면 다른 오류 코드로 답하므로 기능이 센다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FindMigrationResultsRequest implements TenantScopedRequest {

    @NotBlank
    private @Nullable String tenantId;

    @NotEmpty
    private @Nullable List<@NotBlank @Size(max = 40) String> reflectRequestIds;
}
