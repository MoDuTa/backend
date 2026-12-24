package com.moduta.account.api.ops;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.application.staff.ChangeAdminStatus.Scope.OPS;

import com.moduta.account.api.AdminStatusRequest;
import com.moduta.account.application.staff.ChangeAdminStatus;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** F-ACC-13 관리자 계정 변경. API-ACC-68 중지, API-ACC-69 재개. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/ops/account/operators/{accountId}")
public class OpsStaffStatusController {
    private final ChangeAdminStatus change;
    private final BusinessNumbers numbers;

    @PostMapping("/stops")
    public ApiResponse<ChangeAdminStatus.Result> stop(
            CurrentUser user, @PathVariable String accountId, @RequestBody AdminStatusRequest request) {
        return ApiResponse.of(change.execute(actor(user), OPS, accountId, request.version(), true));
    }

    @PostMapping("/resumes")
    public ApiResponse<ChangeAdminStatus.Result> resume(
            CurrentUser user, @PathVariable String accountId, @RequestBody AdminStatusRequest request) {
        return ApiResponse.of(change.execute(actor(user), OPS, accountId, request.version(), false));
    }

    // API-ACC-68은 처리할 건수를 포함하되 원 요청 번호나 배정 내역은 노출하지 않는다.
    @ExceptionHandler
    ResponseEntity<Map<String, Object>> remaining(ChangeAdminStatus.AssignmentsRemain error) {
        var code = error.getErrorCode();
        var requestId = Objects.requireNonNullElseGet(LogContext.requestId(), numbers::next);
        return ResponseEntity.status(code.getStatus())
                .body(Map.of(
                        "code",
                        code.name(),
                        "message",
                        code.getMessage(),
                        "requestId",
                        requestId,
                        "details",
                        Map.of("remainingCount", error.remainingCount)));
    }
}
