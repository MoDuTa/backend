package com.moduta.tenant.application.tenant.dto;

import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-TNT-12 정리 확인 · 철거 승인 확인 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TeardownApprovalResult {
    private final String tenantId;
    private final String jobId;
    private final @Nullable String evidenceId;
    private final @Nullable Long endAppliedNo;
    private final @Nullable Long verifyRound;
    private final @Nullable RentalHandoverCheck refreshAfterResponse;
    private final @Nullable String reasonCode;
    private final Instant checkedAt;

    public boolean isApproved() {
        return reasonCode == null;
    }
}
