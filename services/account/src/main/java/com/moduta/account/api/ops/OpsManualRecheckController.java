package com.moduta.account.api.ops;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.application.staff.RecheckManualCheck;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-ACC-25 배송기사 계정 중지 결과 재확인 A1, F-ACC-26 시민 탈퇴 결과 재확인 A2. API-ACC-75 수동 확인 건 재확인 실행. */
@RestController
@RequiredArgsConstructor
public class OpsManualRecheckController {
    private final RecheckManualCheck recheck;

    @PostMapping("/ops/account/manual-checks/{manualCheckId}/rechecks")
    public ApiResponse<?> recheck(
            CurrentUser user, IdempotencyKey key, @PathVariable String manualCheckId, @RequestBody JsonNode body) {
        if (!body.path("reason").isString() || body.size() != 1) throw ACC_INVALID_REQUEST.failure();
        return ApiResponse.of(recheck.execute(
                actor(user), key, manualCheckId, body.path("reason").asString()));
    }
}
