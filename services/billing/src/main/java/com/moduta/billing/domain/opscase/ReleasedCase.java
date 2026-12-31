package com.moduta.billing.domain.opscase;

import org.jspecify.annotations.Nullable;

/**
 * 담당 계정이 중지되거나 버전이 올라 배정을 푼 건.
 *
 * @param assignSeq 풀면서 올린 배정 변경 순서
 */
public record ReleasedCase(
        String caseId, OpsCaseType type, @Nullable String tenantId, long assignSeq) {}
