package com.moduta.billing.domain.opscase;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 새로 열 확인 건.
 *
 * @param targetId 대상 번호. 같은 종류의 같은 대상은 한 건만 연다
 * @param detail 받은 값과 저장한 값처럼 확인에 필요한 내용
 */
public record OpsCase(
        String caseId,
        OpsCaseType type,
        OpsCaseTarget target,
        String targetId,
        String tenantId,
        String userId,
        Map<String, ?> detail,
        OffsetDateTime openedAt) {}
