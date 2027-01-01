package com.moduta.billing.application.opscase.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 목록에 보이는 확인할 건 하나. 원거래 내용과 금액은 없다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CaseSummaryResult {
    private final String caseId;
    private final String caseType;
    private final @Nullable String tenantId;

    /** 배정 대기면 null */
    private final @Nullable String assigneeId;

    private final long assignSeq;
    private final @Nullable OffsetDateTime assignedAt;
    private final OffsetDateTime openedAt;
}
