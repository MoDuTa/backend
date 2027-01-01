package com.moduta.tenant.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-TNT-12 정리 확인 · 철거 승인 확인 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TeardownApprovalResponse {
    private final String tenantId;
    private final String jobId;
    private final @Nullable String evidenceId;
    private final @Nullable Long endAppliedNo;
    private final @Nullable Long verifyRound;
    private final @Nullable String reasonCode;
    private final OffsetDateTime checkedAt;

    @JsonProperty("isApproved")
    private final boolean approved;
}
