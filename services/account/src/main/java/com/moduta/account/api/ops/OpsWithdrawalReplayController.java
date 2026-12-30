package com.moduta.account.api.ops;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.application.manualcheck.ReplayWithdrawalConfirmation;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-ACC-26 시민 탈퇴 결과 재확인 A1. API-ACC-54 탈퇴 확정 통지 재전송. */
@RestController
@RequiredArgsConstructor
public class OpsWithdrawalReplayController {
    private final ReplayWithdrawalConfirmation replay;

    @PostMapping("/ops/account/withdrawals/{withdrawalRequestId}/confirm-replays")
    public ApiResponse<ReplayWithdrawalConfirmation.Result> replay(
            CurrentUser user, @PathVariable String withdrawalRequestId, @RequestBody JsonNode body) {
        return ApiResponse.of(replay.execute(
                actor(user),
                withdrawalRequestId,
                field(body, "userId"),
                field(body, "evidenceRef"),
                field(body, "reason")));
    }

    private static String field(JsonNode body, String name) {
        var value = body.path(name);
        if (!value.isString()) throw ACC_INVALID_REQUEST.failure();
        return value.asString();
    }
}
