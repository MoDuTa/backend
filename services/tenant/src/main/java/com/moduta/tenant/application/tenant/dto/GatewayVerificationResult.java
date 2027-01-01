package com.moduta.tenant.application.tenant.dto;

import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-TNT-12 정리 확인 · Gateway 검증 상태 조회 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GatewayVerificationResult {
    private final String tenantId;
    private final @Nullable Long endAppliedNo;
    private final @Nullable Integer verifyRound;
    private final @Nullable String verificationType;
    private final @Nullable Boolean hasLinkedRides;
    private final @Nullable Boolean hasViewableRides;
    private final @Nullable Boolean historyAccessChanged;
    private final @Nullable String affectedEvidenceId;
    private final @Nullable String deploymentEvidenceId;
    private final @Nullable Instant rentalCheckedAt;
    private final Instant checkedAt;
    private final @Nullable RentalHandoverCheck refreshAfterResponse;
}
