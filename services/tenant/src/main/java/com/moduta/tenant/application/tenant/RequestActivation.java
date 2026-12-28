package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.idempotency.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-TNT-03 활성화·재개 요청. 점검은 멱등 처리 트랜잭션 밖에서 실행한다. */
@Service
@RequiredArgsConstructor
public class RequestActivation {
    private final JdbcClient jdbc;
    private final TenantTransitions transitions;
    private final BusinessNumbers numbers;
    private final Readiness readiness;
    private final IdempotentExecutor keys;

    public record Command(
            String tenantId, String actor, @Nullable String reason) {}

    record Result(
            String result,
            @Nullable String requestId,
            @Nullable String requestStatus,
            Readiness.Check check) {}

    public IdempotentResponse execute(Command command, @Nullable IdempotencyKey key) {
        String id = command.tenantId;
        if (key != null) {
            if (command.reason == null || command.reason.isBlank()) throw TNT_INVALID_INPUT.failure();
            var prior = keys.find("API-TNT-05", key, command);
            if (prior.isPresent()) return prior.get();
        }
        var area = transitions.area(id, false);
        if (key != null && (!("READY".equals(area.status()) || "PAUSED".equals(area.status())) || pending(id))) {
            // 같은 키가 최초 조회 직후 확정된 경우 최초 응답이 우선한다.
            var prior = keys.find("API-TNT-05", key, command);
            if (prior.isPresent()) return prior.get();
            area.requestType();
            throw TNT_PENDING_REQUEST_EXISTS.failure();
        }
        var type = area.requestType();
        if (key == null && pending(id)) throw TNT_PENDING_REQUEST_EXISTS.failure();
        var result = readiness.evaluate(id, type, null);
        if (key == null) return IdempotentResponse.temporary(200, ApiResponse.of(result.check()));
        return keys.execute("API-TNT-05", key, command, () -> {
            var current = transitions.area(id, true);
            if (!area.equals(current)) throw TNT_STATUS_CHANGED.failure();
            if (pending(id)) throw TNT_PENDING_REQUEST_EXISTS.failure();
            if (!result.check().isPassed())
                return IdempotentResponse.temporary(
                        200, ApiResponse.of(new Result("NOT_PASSED", null, null, result.check())));
            var request = numbers.next();

            var proof = result.evidence();
            jdbc.sql("""
                INSERT INTO activation_request(request_id,tenant_id,request_type,status,reason,submitted_by,submitted_at,
                is_policy_ready,pass_count,return_station_count,rentable_station_count,driver_count,migration_check,
                migration_reason,policy_source_revision,import_version_id)
                VALUES (?,?,?,'PENDING',?,?,clock_timestamp(),true,?,?,?,?,?,?,?,?)
                """)
                    .params(
                            request,
                            id,
                            type,
                            java.util.Objects.requireNonNull(command.reason),
                            command.actor,
                            result.measured("PASS_PRODUCT"),
                            result.measured("STATION"),
                            result.measured("BIKE"),
                            result.measured("DRIVER"),
                            proof.migrationCheck())
                    .param(result.migrationReason())
                    .param(proof.policySourceRevision())
                    .param(proof.importVersionId())
                    .update();
            jdbc.sql("""
                INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,request_id,reason)
                VALUES (?,'SUBMIT','TENANT_MASTER',?,?,?)
                """).params(id, command.actor, request, command.reason).update();
            transitions.notify(current, "TNT_ACTIVATION_SUBMITTED", request, type, null);
            return IdempotentResponse.confirmed(
                    201, ApiResponse.of(new Result("SUBMITTED", request, "PENDING", result.check())));
        });
    }

    private boolean pending(String id) {
        return jdbc.sql("SELECT EXISTS(SELECT FROM activation_request WHERE tenant_id=? AND status='PENDING')")
                .param(id)
                .query(Boolean.class)
                .single();
    }
}
