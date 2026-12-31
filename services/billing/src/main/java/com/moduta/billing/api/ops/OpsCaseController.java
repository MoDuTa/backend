package com.moduta.billing.api.ops;

import com.moduta.billing.api.UuidV7;
import com.moduta.billing.api.ops.dto.AssignCaseRequest;
import com.moduta.billing.api.ops.dto.AssignCaseResponse;
import com.moduta.billing.api.ops.dto.CaseResponse;
import com.moduta.billing.api.ops.dto.OperatorResponse;
import com.moduta.billing.api.ops.mapper.OpsCaseApiMapper;
import com.moduta.billing.application.opscase.AssignCase;
import com.moduta.billing.application.opscase.ListAssignableOperators;
import com.moduta.billing.application.opscase.ListCases;
import com.moduta.billing.application.opscase.dto.CaseCursor;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.ListCasesQuery;
import com.moduta.billing.application.opscase.dto.OperatorCursor;
import com.moduta.billing.application.opscase.dto.OperatorResult;
import com.moduta.billing.domain.opscase.AssignState;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-BIL-21 미결 결제·환불 상태 확인(수동 확인 배정). 중앙 MASTER만 쓰고, 역할은 Gateway가 확인한다. */
@RestController
@RequestMapping("/ops/billing")
@RequiredArgsConstructor
public class OpsCaseController {

    private final ListCases listCases;
    private final AssignCase assignCase;
    private final ListAssignableOperators listAssignableOperators;
    private final OpsCaseApiMapper mapper;
    private final CursorCodec cursors;

    /** API-BIL-14 수동 확인 건의 배정 목록 */
    @GetMapping("/cases")
    public PageResponse<CaseResponse> listCases(
            @RequestParam(defaultValue = "WAITING") AssignState assignState,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        PageSlice<CaseSummaryResult, CaseCursor> page = listCases.execute(ListCasesQuery.builder()
                .assignState(assignState)
                .after(cursors.decode(cursor, CaseCursor.class, "cases", assignState))
                .size(size)
                .build());
        return PageResponse.of(
                page.items().stream().map(mapper::toResponse).toList(),
                cursors.encode(page.nextKey(), "cases", assignState),
                page.size());
    }

    /** API-BIL-15 수동 확인 건 배정·재배정 */
    @PostMapping("/cases/{caseId}/assignments")
    public ApiResponse<AssignCaseResponse> assignCase(
            @PathVariable @Pattern(regexp = UuidV7.PATTERN) String caseId,
            @Valid @RequestBody AssignCaseRequest request,
            CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(assignCase.execute(mapper.toCommand(caseId, user.userId(), request))));
    }

    /** API-BIL-26 배정할 수 있는 담당 계정 목록 */
    @GetMapping("/operators")
    public PageResponse<OperatorResponse> listOperators(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        PageSlice<OperatorResult, OperatorCursor> page =
                listAssignableOperators.execute(cursors.decode(cursor, OperatorCursor.class, "operators"), size);
        return PageResponse.of(
                page.items().stream().map(mapper::toResponse).toList(),
                cursors.encode(page.nextKey(), "operators"),
                page.size());
    }
}
