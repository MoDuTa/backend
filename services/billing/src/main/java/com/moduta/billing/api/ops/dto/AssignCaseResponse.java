package com.moduta.billing.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-BIL-15 수동 확인 건 배정·재배정. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AssignCaseResponse {
    private final String caseId;
    private final String assigneeId;
    private final long assigneeVersion;
    private final long assignSeq;
    private final OffsetDateTime assignedAt;
}
