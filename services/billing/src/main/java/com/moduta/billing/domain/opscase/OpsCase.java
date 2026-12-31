package com.moduta.billing.domain.opscase;

import java.time.OffsetDateTime;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 새로 열 확인 건.
 *
 * @param targetId 대상 번호. 같은 종류의 같은 대상은 한 건만 연다
 * @param tenantId 회원 단위 건이거나, 저장한 업무를 찾지 못했고 받은 값에도 없으면 null
 * @param userId 저장한 업무를 찾지 못했고 받은 값에도 없으면 null
 * @param detail 받은 값과 저장한 값처럼 확인에 필요한 내용. 대상에 모두 저장돼 있으면 null
 */
public record OpsCase(
        String caseId,
        OpsCaseType type,
        OpsCaseTarget target,
        String targetId,
        @Nullable String tenantId,
        @Nullable String userId,
        @Nullable Map<String, ?> detail,
        OffsetDateTime openedAt) {}
