package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.tenant.infra.client.MasterClient;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-TNT-16 지자체 MASTER 발급·재요청 */
@Service
@RequiredArgsConstructor
public class RequestMaster {
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final MasterClient account;

    public record Command(long expectedVersion, String managerName) {}

    public record Result(
            String result,
            String masterIssuanceStatus,
            @Nullable String loginId,
            @Nullable String temporaryPassword,
            @Nullable Instant temporaryExpiresAt,
            long version) {
        @Override
        public String toString() {
            return "Master[" + result + "]";
        }
    }

    private record State(String issuance, long version) {}

    private record Attempt(State previous, long historyId) {}

    private boolean hasLaterAttempt(String id, long historyId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM operation_history
                WHERE tenant_id=? AND operation_type='ISSUE' AND history_id>?)
                """).params(id, historyId).query(Boolean.class).single();
    }

    private void recordResult(String id, long historyId, String result) {
        jdbc.sql(
                        "UPDATE operation_history SET after_value=jsonb_build_object('result',?::text) WHERE tenant_id=? AND history_id=? AND operation_type='ISSUE'")
                .params(result, id, historyId)
                .update();
    }

    private State lock(String id) {
        return jdbc.sql("SELECT * FROM tenant WHERE tenant_id=? FOR UPDATE")
                .param(id)
                .query((r, n) -> {
                    if (!r.getString("operation_status").equals("REGISTERED")
                            || !r.getString("deployment_status").equals("COMPLETED"))
                        throw TNT_ISSUANCE_NOT_ALLOWED.failure();
                    return new State(r.getString("master_issuance_status"), r.getLong("version"));
                })
                .optional()
                .orElseThrow(TNT_TENANT_NOT_FOUND::failure);
    }

    private long update(String id, String status) {
        return jdbc.sql(
                        "UPDATE tenant SET master_issuance_status=?,version=version+1 WHERE tenant_id=? RETURNING version")
                .params(status, id)
                .query(Long.class)
                .single();
    }

    public Result execute(String id, Command c, String actor) {
        TenantRegistration.id(id);
        if (c.expectedVersion() < 1
                || c.managerName() == null
                || c.managerName().isBlank()) throw TNT_INVALID_INPUT.failure();
        var attempt = tx.execute(s -> {
            var state = lock(id);
            if (state.version() != c.expectedVersion()) throw TNT_VERSION_CONFLICT.failure();
            if (state.issuance().equals("ISSUED")) throw TNT_ISSUANCE_NOT_ALLOWED.failure();
            update(id, "UNKNOWN");
            // 응답 유실 또는 프로세스 종료 시에도 발급 결과는 미확인으로 남긴다.
            long historyId = jdbc.sql("""
                    INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,after_value)
                    VALUES (?,'ISSUE','CENTRAL_MASTER',?,jsonb_build_object('result','UNKNOWN')) RETURNING history_id
                    """).params(id, actor).query(Long.class).single();
            return new Attempt(state, historyId);
        });
        MasterClient.Result reply;
        try {
            reply = account.issue(new MasterClient.Request(id, c.managerName(), actor))
                    .data();
        } catch (RemoteCallException e) {
            if (e.hasCode("ACC_MANAGER_NAME_INVALID")
                    || e.hasCode("ACC_TENANT_ENDED")
                    || e.hasCode("ACC_REQUESTER_INVALID")) {
                tx.executeWithoutResult(s -> {
                    var current = lock(id);
                    recordResult(id, attempt.historyId(), "REJECTED");
                    // 정보 수정도 버전을 올리므로 지자체 잠금 안에서 후속 발급 이력만 대조한다.
                    if ("NOT_ISSUED".equals(attempt.previous().issuance())
                            && "UNKNOWN".equals(current.issuance())
                            && !hasLaterAttempt(id, attempt.historyId())) {
                        update(id, "NOT_ISSUED");
                    }
                });
                if (e.hasCode("ACC_TENANT_ENDED")) throw TNT_ISSUANCE_NOT_ALLOWED.failure();
                if (e.hasCode("ACC_REQUESTER_INVALID")) throw TNT_FORBIDDEN.failure();
                throw TNT_MANAGER_NAME_REJECTED.failure();
            }
            return unknown(id);
        }
        if (reply == null
                || reply.loginId() == null
                || !("ISSUED".equals(reply.result()) || "ALREADY_EXISTS".equals(reply.result()))) return unknown(id);
        return tx.execute(s -> {
            var current = lock(id);
            long version = current.issuance().equals("ISSUED") ? current.version() : update(id, "ISSUED");
            boolean created = "ISSUED".equals(reply.result());
            String result = created ? "CREATED" : "EXISTING";
            recordResult(id, attempt.historyId(), result);
            return new Result(
                    result,
                    "ISSUED",
                    reply.loginId(),
                    created ? reply.temporaryPassword() : null,
                    created ? reply.temporaryExpiresAt() : null,
                    version);
        });
    }

    private Result unknown(String id) {
        return tx.execute(s -> {
            var current = lock(id);
            if ("ISSUED".equals(current.issuance())) throw TNT_VERSION_CONFLICT.failure();
            return new Result("UNKNOWN", "UNKNOWN", null, null, null, current.version());
        });
    }
}
