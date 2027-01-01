package com.moduta.billing.application.opscase.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-BIL-21 수동 확인 건의 배정과 재배정. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AssignCaseCommand {
    private final String caseId;

    /** 배정하는 중앙 MASTER */
    private final String masterId;

    private final String assigneeId;

    /** 목록에서 읽은 배정 변경 순서 */
    private final long expectedAssignSeq;
}
