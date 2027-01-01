package com.moduta.billing.application.opscase.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 배정할 수 있는 담당 계정 하나. 사본에 이름이 없어 번호만 있다(D-BIL-52). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OperatorResult {
    private final String accountId;
    private final long stateVersion;
    private final long openCaseCount;
    private final OffsetDateTime syncedAt;
}
