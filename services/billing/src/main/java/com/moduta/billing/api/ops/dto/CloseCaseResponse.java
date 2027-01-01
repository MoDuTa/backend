package com.moduta.billing.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-BIL-18 원거래 대조 결과 기록과 종료. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CloseCaseResponse {
    private final String caseId;
    private final String status;
    private final OffsetDateTime closedAt;
}
