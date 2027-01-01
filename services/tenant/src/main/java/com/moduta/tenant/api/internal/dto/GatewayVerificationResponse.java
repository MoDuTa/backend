package com.moduta.tenant.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-TNT-12 정리 확인 · Gateway 검증 상태 조회 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GatewayVerificationResponse {
    private final String tenantId;
    private final @Nullable Long endAppliedNo;
    private final @Nullable Integer verifyRound;
    private final @Nullable String verificationType;
    private final @Nullable Boolean hasLinkedRides;
    private final @Nullable Boolean hasViewableRides;
    private final @Nullable Boolean historyAccessChanged;
    private final @Nullable String affectedEvidenceId;
    private final @Nullable String deploymentEvidenceId;
    private final @Nullable OffsetDateTime rentalCheckedAt;
    private final OffsetDateTime checkedAt;
}
