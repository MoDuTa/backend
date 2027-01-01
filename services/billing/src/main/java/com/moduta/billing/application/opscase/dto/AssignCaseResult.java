package com.moduta.billing.application.opscase.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-21 수동 확인 건의 배정과 재배정. 지금 배정. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AssignCaseResult {
    private final String caseId;
    private final String assigneeId;
    private final long assigneeVersion;
    private final long assignSeq;
    private final OffsetDateTime assignedAt;
}
