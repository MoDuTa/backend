package com.moduta.billing.application.opscase.mapper;

import com.moduta.billing.application.opscase.dto.AssignCaseResult;
import com.moduta.billing.application.opscase.dto.CaseDetailResult;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.OperatorResult;
import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.opscase.AssignableOperator;
import com.moduta.billing.domain.opscase.ManualCheckCase;
import com.moduta.billing.domain.opscase.ManualCheckCase.Assignment;
import com.moduta.billing.domain.opscase.OpsCaseHistory;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 확인할 건과 담당 계정 → 결과. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface CaseResultMapper {

    /** 배정 대기면 담당 계정과 배정 시각이 null이다. */
    default CaseSummaryResult toSummary(ManualCheckCase opsCase) {
        @Nullable Assignment assignment = opsCase.assignment();
        return CaseSummaryResult.builder()
                .caseId(opsCase.caseId())
                .caseType(opsCase.type().name())
                .tenantId(opsCase.tenantId())
                .assigneeId(assignment == null ? null : assignment.assigneeId())
                .assignSeq(opsCase.assignSeq())
                .assignedAt(assignment == null ? null : assignment.assignedAt())
                .openedAt(opsCase.openedAt())
                .build();
    }

    AssignCaseResult toAssignResult(String caseId, long assignSeq, Assignment assignment);

    OperatorResult toOperator(AssignableOperator operator);

    CaseDetailResult.DiffRefundResult toDiffRefund(DiffRefund refund);

    CaseDetailResult.History toHistory(OpsCaseHistory history);
}
