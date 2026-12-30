package com.moduta.tenant.application.tenant.dto;

import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-TNT-17 지역 서비스 배포 결과 반영 · 배포 유효성 확인 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DeploymentEligibilityResult {
    private final String tenantId;
    private final String jobId;
    private final @Nullable String currentJobId;
    private final @Nullable String reasonCode;
    private final Instant checkedAt;

    public boolean isExecutable() {
        return reasonCode == null;
    }
}
