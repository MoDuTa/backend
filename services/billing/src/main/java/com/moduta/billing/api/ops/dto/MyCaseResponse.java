package com.moduta.billing.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-16 본인 배정 건 목록의 한 줄. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyCaseResponse {
    private final String caseId;
    private final String caseType;
    private final @Nullable String tenantId;
    private final long assignSeq;
    private final @Nullable OffsetDateTime assignedAt;
    private final OffsetDateTime openedAt;
}
