package com.moduta.billing.api.ops.mapper;

import com.moduta.billing.api.ops.dto.AssignCaseRequest;
import com.moduta.billing.api.ops.dto.AssignCaseResponse;
import com.moduta.billing.api.ops.dto.CaseResponse;
import com.moduta.billing.api.ops.dto.OperatorResponse;
import com.moduta.billing.application.opscase.dto.AssignCaseCommand;
import com.moduta.billing.application.opscase.dto.AssignCaseResult;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.OperatorResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-14·15·26의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface OpsCaseApiMapper {

    CaseResponse toResponse(CaseSummaryResult result);

    OperatorResponse toResponse(OperatorResult result);

    AssignCaseResponse toResponse(AssignCaseResult result);

    default AssignCaseCommand toCommand(String caseId, String masterId, AssignCaseRequest request) {
        return AssignCaseCommand.builder()
                .caseId(caseId)
                .masterId(masterId)
                .assigneeId(Objects.requireNonNull(request.getAssigneeId()))
                .expectedAssignSeq(Objects.requireNonNull(request.getExpectedAssignSeq()))
                .build();
    }

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
