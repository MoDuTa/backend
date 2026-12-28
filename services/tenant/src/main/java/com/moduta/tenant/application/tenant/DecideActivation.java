package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-TNT-04 활성화·재개 요청 처리, F-TNT-03 A2 요청 취소 */
@Service
@RequiredArgsConstructor
public class DecideActivation {
    private final TenantTransitions transitions;
    private final ActivationRequests requests;
    private final Readiness readiness;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final TransactionTemplate transaction;

    public enum Action {
        ACCEPT,
        REJECT,
        WITHDRAW
    }

    public record Command(
            String request,
            String actor,
            @Nullable String scope,
            Action action,
            @Nullable String rejection,
            @Nullable String document,
            @Nullable LocalDate received) {}

    record Acceptance(
            String result,
            String requestId,
            String requestStatus,
            String tenantId,
            String operationStatus,
            long appliedNo,
            @Nullable OffsetDateTime appliedAt,
            Readiness.Check check) {}

    record Rejection(
            String requestId,
            String requestStatus,
            String tenantId,
            String operationStatus,
            OffsetDateTime handledAt) {}

    record Withdrawal(String requestId, String requestStatus, OffsetDateTime handledAt) {}

    public Object execute(Command command) {
        if ((command.document == null) != (command.received == null)
                || (command.document != null && command.document.isBlank())
                || (command.rejection != null && command.rejection.isBlank())) throw TNT_INVALID_INPUT.failure();
        var before = requests.load(command.scope, command.request, false);
        before.pending();
        String id = before.request().tenantId();
        if (command.action != Action.ACCEPT) {
            return transaction.execute(s -> close(command, transitions.area(id, true)));
        }
        if (!before.eligible()) throw TNT_STATUS_CHANGED.failure();
        var evaluation = readiness.evaluate(
                id, before.request().requestType(), before.submission().evidence());
        return transaction.execute(s -> {
            // 취소·반려와 같은 잠금 순서. 외부 점검 중 달라진 요청이나 지자체에는 적용하지 않는다.
            var area = transitions.area(id, true);
            var current = requests.load(id, command.request, true);
            if (!current.equals(before) || !current.eligible()) throw TNT_STATUS_CHANGED.failure();
            if (!evaluation.check().isPassed())
                return new Acceptance(
                        "NOT_PASSED",
                        command.request,
                        "PENDING",
                        id,
                        area.status(),
                        area.applied(),
                        null,
                        evaluation.check());
            var proof = evaluation.evidence();
            if (jdbc.sql("""
                UPDATE activation_request SET status='ACCEPTED',handled_at=clock_timestamp(),handled_by=?,
                    accepted_migration_check=?,accepted_source_revision=?,accepted_import_version_id=?
                WHERE tenant_id=? AND request_id=? AND status='PENDING'
                """)
                            .params(command.actor, proof.migrationCheck())
                            .param(proof.policySourceRevision())
                            .param(proof.importVersionId())
                            .params(id, command.request)
                            .update()
                    != 1) throw TNT_REQUEST_ALREADY_HANDLED.failure();
            var applied = transitions.apply(area, command.request, command.actor, command.document, command.received);
            transitions.notify(
                    area,
                    "TNT_ACTIVATION_ACCEPTED",
                    command.request,
                    current.request().requestType(),
                    null);
            return new Acceptance(
                    "ACCEPTED",
                    command.request,
                    "ACCEPTED",
                    id,
                    "ACTIVE",
                    applied.appliedNo(),
                    applied.appliedAt(),
                    evaluation.check());
        });
    }

    private Object close(Command command, TenantTransitions.Area area) {
        var row = requests.load(area.id(), command.request, true);
        row.pending();
        boolean cancel = command.action == Action.WITHDRAW;
        String status = cancel ? "CANCELLED" : "REJECTED";
        var now = time.now().atOffset(ZoneOffset.ofHours(9));
        if (jdbc.sql("""
            UPDATE activation_request SET status=?,handled_by=?,handled_at=?,reject_reason=?
            WHERE tenant_id=? AND request_id=? AND status='PENDING'
            """)
                        .params(status, command.actor, Timestamp.from(now.toInstant()))
                        .param(command.rejection)
                        .params(area.id(), command.request)
                        .update()
                != 1) throw TNT_REQUEST_ALREADY_HANDLED.failure();
        jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,request_id,reason)
            VALUES (?,?,?,?,?,?)
            """)
                .params(
                        area.id(),
                        command.action.name(),
                        cancel ? "TENANT_MASTER" : "CENTRAL_MASTER",
                        command.actor,
                        command.request)
                .param(command.rejection)
                .update();
        if (cancel) return new Withdrawal(command.request, status, now);
        transitions.notify(
                area, "TNT_ACTIVATION_REJECTED", command.request, row.request().requestType(), command.rejection);
        return new Rejection(command.request, status, area.id(), area.status(), now);
    }
}
