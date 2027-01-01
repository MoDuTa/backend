package com.moduta.billing.domain.opscase;

import java.time.OffsetDateTime;

/**
 * 건을 배정할 수 있는 담당 계정.
 *
 * @param openCaseCount 이 계정에 배정된 열린 건 수
 * @param syncedAt 통지나 대조로 사본을 마지막에 맞춘 시각
 */
public record AssignableOperator(String accountId, long stateVersion, long openCaseCount, OffsetDateTime syncedAt) {}
