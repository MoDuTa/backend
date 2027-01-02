package com.moduta.billing.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-BIL-26 배정할 수 있는 담당 계정 목록의 한 줄. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OperatorResponse {
    private final String accountId;
    private final long stateVersion;
    private final long openCaseCount;
    private final OffsetDateTime syncedAt;
}
