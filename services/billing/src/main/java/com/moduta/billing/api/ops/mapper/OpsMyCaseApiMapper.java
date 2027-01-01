package com.moduta.billing.api.ops.mapper;

import com.moduta.billing.api.ops.dto.CloseCaseRequest;
import com.moduta.billing.api.ops.dto.CloseCaseResponse;
import com.moduta.billing.api.ops.dto.MyCaseDetailResponse;
import com.moduta.billing.api.ops.dto.MyCaseResponse;
import com.moduta.billing.api.ops.dto.RestartDiffRefundRequest;
import com.moduta.billing.api.ops.dto.RestartDiffRefundResponse;
import com.moduta.billing.application.opscase.dto.CaseDetailResult;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.CloseMyCaseCommand;
import com.moduta.billing.application.opscase.dto.CloseMyCaseResult;
import com.moduta.billing.application.opscase.dto.RestartDiffRefundCommand;
import com.moduta.billing.application.opscase.dto.RestartDiffRefundResult;
import com.moduta.common.web.user.CurrentUser;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-BIL-16~19의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface OpsMyCaseApiMapper {

    MyCaseResponse toResponse(CaseSummaryResult result);

    /** 차액 환불 건이 아니면 {@code diffRefund}를, 받은 값을 모두 저장해 둔 건이면 {@code detail}을 null 그대로 넘긴다. */
    default MyCaseDetailResponse toResponse(CaseDetailResult result) {
        CaseDetailResult.@Nullable DiffRefundResult diffRefund = result.getDiffRefund();
        return MyCaseDetailResponse.builder()
                .caseId(result.getCaseId())
                .caseType(result.getCaseType())
                .targetType(result.getTargetType())
                .targetId(result.getTargetId())
                .tenantId(result.getTenantId())
                .userId(result.getUserId())
                .status(result.getStatus())
                .assignSeq(result.getAssignSeq())
                .detail(result.getDetail())
                .paymentId(result.getPaymentId())
                .paymentItemId(result.getPaymentItemId())
                .diffRefund(diffRefund == null ? null : toDiffRefund(diffRefund))
                .history(result.getHistory().stream().map(this::toHistory).toList())
                .build();
    }

    MyCaseDetailResponse.DiffRefund toDiffRefund(CaseDetailResult.DiffRefundResult result);

    MyCaseDetailResponse.History toHistory(CaseDetailResult.History result);

    default CloseMyCaseCommand toCommand(String caseId, CurrentUser user, CloseCaseRequest request) {
        return CloseMyCaseCommand.builder()
                .caseId(caseId)
                .operatorId(user.userId())
                .loginVersion(user.accountStatusVersion())
                .checkResult(Objects.requireNonNull(request.getCheckResult()))
                .reason(Objects.requireNonNull(request.getReason()))
                .build();
    }

    default CloseCaseResponse toResponse(CloseMyCaseResult result) {
        return CloseCaseResponse.builder()
                .caseId(result.caseId())
                .status("CLOSED")
                .closedAt(toKoreanTime(result.closedAt()))
                .build();
    }

    default RestartDiffRefundCommand toCommand(String caseId, CurrentUser user, RestartDiffRefundRequest request) {
        return RestartDiffRefundCommand.builder()
                .caseId(caseId)
                .operatorId(user.userId())
                .loginVersion(user.accountStatusVersion())
                .expectedAttemptSeq(Objects.requireNonNull(request.getExpectedAttemptSeq()))
                .checkResult(Objects.requireNonNull(request.getCheckResult()))
                .reason(Objects.requireNonNull(request.getReason()))
                .build();
    }

    RestartDiffRefundResponse toResponse(RestartDiffRefundResult result);

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
