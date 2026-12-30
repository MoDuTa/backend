package com.moduta.account.api.internal;

import com.moduta.account.application.signup.*;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-29 이관 회원 일괄 등록. 내부 토큰으로 확인한 지역 Integration만 호출한다. */
@RestController
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.INTEGRATION)
@RequestMapping("/internal/account/migrations")
public class MigrationController {
    private final PrecheckMigration precheck;
    private final RegisterMigration register;
    private final CloseMigration close;

    private final ApplyMigrationRetention retention;

    @PostMapping("/member-retentions")
    public ApiResponse<ApplyMigrationRetention.Result> retentions(
            @RequestHeader("X-Tenant-ID") String tenant, @RequestBody ApplyMigrationRetention.Command command) {
        return ApiResponse.of(retention.execute(tenant, command));
    }

    @PostMapping("/member-closures")
    public ApiResponse<CloseMigration.Result> closures(
            @RequestHeader("X-Tenant-ID") String tenant, @RequestBody CloseMigration.Command command) {
        return ApiResponse.of(close.execute(tenant, command));
    }

    @PostMapping("/prechecks")
    public ApiResponse<PrecheckMigration.Result> prechecks(
            @RequestHeader("X-Tenant-ID") String tenant, @RequestBody PrecheckMigration.Command command) {
        return ApiResponse.of(precheck.execute(tenant, command));
    }

    @PostMapping("/members")
    public ApiResponse<?> members(IdempotencyKey key, @RequestBody RegisterMigration.Command command) {
        var outcomes = register.execute(key, command).outcomes();
        var members = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < outcomes.size(); i++) {
            var m = command.members().get(i);
            var o = outcomes.get(i);
            var row = new LinkedHashMap<String, Object>();
            row.put("accountRequestId", m.accountRequestId());
            row.put("sourceSystemId", m.sourceSystemId());
            row.put("legacyMemberId", m.legacyMemberId());
            row.put("issueSeq", m.issueSeq());
            row.put("result", o.result());
            row.put("reason", o.reason());
            row.put("userId", o.userId());
            row.put("firstRequestId", o.firstRequestId());
            row.put("firstAcceptedAt", o.firstAcceptedAt());
            row.put("isFirstLoginPending", o.isFirstLoginPending());
            row.put("firstLoginCompletedAt", o.firstLoginCompletedAt());
            members.add(row);
        }
        return ApiResponse.of(Map.of("members", members));
    }
}
