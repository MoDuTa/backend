package com.moduta.billing.api.ops;

import com.moduta.billing.api.UuidV7;
import com.moduta.billing.api.ops.dto.CloseCaseRequest;
import com.moduta.billing.api.ops.dto.CloseCaseResponse;
import com.moduta.billing.api.ops.dto.MyCaseDetailResponse;
import com.moduta.billing.api.ops.dto.MyCaseResponse;
import com.moduta.billing.api.ops.dto.RestartDiffRefundRequest;
import com.moduta.billing.api.ops.dto.RestartDiffRefundResponse;
import com.moduta.billing.api.ops.mapper.OpsMyCaseApiMapper;
import com.moduta.billing.application.opscase.CloseMyCase;
import com.moduta.billing.application.opscase.GetMyCase;
import com.moduta.billing.application.opscase.ListMyCases;
import com.moduta.billing.application.opscase.RestartDiffRefund;
import com.moduta.billing.application.opscase.dto.CaseCursor;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.ListMyCasesQuery;
import com.moduta.billing.application.opscase.dto.RestartDiffRefundResult;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F-BIL-21 미결 결제·환불 상태 확인(담당자의 조회, 종료, 차액 환불 재시작). 청구 운영 담당자만 쓰고, 역할은 Gateway가 확인한다.
 *
 * <p>본인 배정인지는 저장한 건을 봐야 알 수 있어 기능 클래스가 확인한다. Gateway가 준 로그인 당시의 계정 상태 버전을 함께 넘긴다.
 */
@RestController
@RequestMapping("/ops/billing/my-cases")
@RequiredArgsConstructor
public class OpsMyCaseController {

    private final ListMyCases listMyCases;
    private final GetMyCase getMyCase;
    private final CloseMyCase closeMyCase;
    private final RestartDiffRefund restartDiffRefund;
    private final OpsMyCaseApiMapper mapper;
    private final CursorCodec cursors;

    /** API-BIL-16 본인 배정 건 목록 */
    @GetMapping
    public PageResponse<MyCaseResponse> listMyCases(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            CurrentUser user) {
        PageSlice<CaseSummaryResult, CaseCursor> page = listMyCases.execute(ListMyCasesQuery.builder()
                .operatorId(user.userId())
                .loginVersion(user.accountStatusVersion())
                .after(cursors.decode(cursor, CaseCursor.class, "my-cases"))
                .size(size)
                .build());
        return PageResponse.of(
                page.items().stream().map(mapper::toResponse).toList(),
                cursors.encode(page.nextKey(), "my-cases"),
                page.size());
    }

    /** API-BIL-17 본인 배정 건 상세 */
    @GetMapping("/{caseId}")
    public ApiResponse<MyCaseDetailResponse> getMyCase(
            @PathVariable @Pattern(regexp = UuidV7.PATTERN) String caseId, CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(getMyCase.execute(caseId, user.userId(), user.accountStatusVersion())));
    }

    /** API-BIL-18 원거래 대조 결과 기록과 종료 */
    @PostMapping("/{caseId}/closures")
    public ApiResponse<CloseCaseResponse> closeMyCase(
            @PathVariable @Pattern(regexp = UuidV7.PATTERN) String caseId,
            @Valid @RequestBody CloseCaseRequest request,
            CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(closeMyCase.execute(mapper.toCommand(caseId, user, request))));
    }

    /** API-BIL-19 실패 확정 뒤 차액 환불 재시작 */
    @PostMapping("/{caseId}/diff-refund-restarts")
    public ResponseEntity<ApiResponse<RestartDiffRefundResponse>> restartDiffRefund(
            @PathVariable @Pattern(regexp = UuidV7.PATTERN) String caseId,
            @Valid @RequestBody RestartDiffRefundRequest request,
            CurrentUser user) {
        RestartDiffRefundResult result = restartDiffRefund.execute(mapper.toCommand(caseId, user, request));
        return ResponseEntity.status(result.isCreated() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.of(mapper.toResponse(result)));
    }
}
