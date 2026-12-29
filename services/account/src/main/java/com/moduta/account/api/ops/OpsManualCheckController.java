package com.moduta.account.api.ops;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.api.ops.mapper.OpsManualCheckApiMapper;
import com.moduta.account.application.manualcheck.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-ACC-31 수동 확인 건 조회·배정. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/ops/account/manual-checks")
public class OpsManualCheckController {
    private final ListManualChecks list;
    private final InspectManualCheck inspect;
    private final OpenWithdrawalConflict open;
    private final AssignManualCheck assign;
    private final OpsManualCheckApiMapper mapper;
    private final CursorCodec cursors;

    // API-ACC-71 수동 확인 건 목록
    @GetMapping
    public PageResponse<ManualCheckSummary> list(CurrentUser user, @RequestParam Map<String, String> query) {
        var caller = actor(user);
        String kind = query.get("kind");
        String status = query.getOrDefault("status", "OPEN");
        boolean root = caller.role().equals("ROOT");
        String assigned = root ? query.get("isAssigned") : null;
        String assignee = root ? query.get("assigneeAccountId") : null;
        Object[] conditions = {"manual-checks", caller.id(), caller.role(), kind, status, assigned, assignee};
        ListManualChecks.Key after;
        int size;
        try {
            after = cursors.decode(query.get("cursor"), ListManualChecks.Key.class, conditions);
            size = Integer.parseInt(query.getOrDefault("size", "20"));
        } catch (BusinessException | NumberFormatException e) {
            throw ACC_INVALID_REQUEST.failure();
        }
        var page = list.execute(caller, new ListManualChecks.Search(kind, status, assigned, assignee, size, after));
        return PageResponse.of(page.items(), cursors.encode(page.nextKey(), conditions), size);
    }

    // API-ACC-72 수동 확인 건 상세
    @GetMapping("/{manualCheckId}")
    public ApiResponse<OpsManualCheckApiMapper.Detail> detail(CurrentUser user, @PathVariable String manualCheckId) {
        var row = inspect.execute(actor(user), manualCheckId);
        return ApiResponse.of(mapper.detail(row, row.summary()));
    }

    // API-ACC-73 확정 통지 충돌 건 등록
    @PostMapping
    public ApiResponse<OpenWithdrawalConflict.Result> open(CurrentUser user, @RequestBody JsonNode body) {
        var origin = body.path("withdrawalRequestId");
        if (!origin.isString()) throw ACC_INVALID_REQUEST.failure();
        return ApiResponse.of(open.execute(actor(user), origin.asString(), reason(body.path("note"))));
    }

    // API-ACC-74 배정·재배정·해제. 명시한 null만 해제다.
    @PutMapping("/{manualCheckId}/assignment")
    public ApiResponse<AssignManualCheck.Result> assign(
            CurrentUser user, @PathVariable String manualCheckId, @RequestBody JsonNode body) {
        var assignee = body.path("assigneeAccountId");
        var seq = body.path("expectedAssignSeq");
        if ((!assignee.isString() && !assignee.isNull()) || !seq.isIntegralNumber() || !seq.canConvertToLong())
            throw ACC_INVALID_REQUEST.failure();
        return ApiResponse.of(assign.execute(
                actor(user),
                manualCheckId,
                assignee.isNull() ? null : assignee.asString(),
                seq.longValue(),
                reason(body.path("reason"))));
    }

    private static String reason(JsonNode value) {
        if (!value.isString()) throw ACC_INVALID_REQUEST.failure();
        return value.asString();
    }
}
