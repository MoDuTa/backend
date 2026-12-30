package com.moduta.account.api.internal;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.application.signup.AcceptGuidance;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-ACC-23 지자체 상태 변경 반영 P1. 지역 Integration의 전체 안내 명단을 받는다. */
@RestController
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.INTEGRATION)
public class InternalGuidanceController {
    private final AcceptGuidance guidance;

    /** API-ACC-78 미완료 회원 안내 명단 접수 */
    @PostMapping("/internal/account/migrations/guidance-lists")
    public ApiResponse<AcceptGuidance.Result> acceptGuidance(
            @RequestHeader("X-Request-ID") String requestId, IdempotencyKey key, @RequestBody JsonNode body) {
        // 허용한 여섯 필드만 읽는다. 추가 개인정보와 숫자·문자열 사이의 자동 변환을 허용하지 않는다.
        var ids = body.path("accountRequestIds");
        if (!requestId.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
                || body.size() != 6
                || !ids.isArray()) throw ACC_INVALID_REQUEST.failure();
        var requests = new ArrayList<String>(ids.size());
        for (var id : ids) requests.add(text(id));
        return ApiResponse.of(guidance.execute(
                key,
                new AcceptGuidance.Command(
                        number(body.path("endAppliedNo")),
                        text(body.path("legacyOrgId")),
                        text(body.path("migrationRef")),
                        number(body.path("listVersion")),
                        text(body.path("totalCount")),
                        requests)));
    }

    private static String text(JsonNode value) {
        if (!value.isString()) throw ACC_INVALID_REQUEST.failure();
        return value.asString();
    }

    private static long number(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw ACC_INVALID_REQUEST.failure();
        return value.longValue();
    }
}
