package com.moduta.tenant.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-TNT-17 지역 서비스 배포 결과 반영 · 배포 유효성 확인 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DeploymentEligibilityResponse {
    private final String tenantId;
    private final String jobId;
    private final @Nullable String currentJobId;
    private final @Nullable String reasonCode;
    private final OffsetDateTime checkedAt;

    @JsonProperty("isExecutable")
    private final boolean executable;
}
