package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.moduta.account.domain.SessionState;
import com.moduta.account.domain.SessionStore;
import com.moduta.common.core.error.BusinessException;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-13 관리자 계정 변경. 중지·재개는 조회 때 본 상태 버전에만 적용한다. */
@Service
@RequiredArgsConstructor
public class ChangeAdminStatus {
    private final StaffAccess access;
    private final SessionStore store;
    private final StaffSessions sessions;
    private final StaffEvents events;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public enum Scope {
        LOCAL("TENANT_MASTER"),
        CENTRAL("CENTRAL_MASTER"),
        OPS("ROOT");

        private final String manager;

        Scope(String manager) {
            this.manager = manager;
        }

        private boolean manages(String role) {
            return switch (this) {
                case LOCAL -> role.equals("TENANT_GENERAL");
                case CENTRAL -> role.equals("CENTRAL_GENERAL") || role.equals("BILLING_OPERATOR");
                case OPS -> role.equals("ACCOUNT_OPERATOR");
            };
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Result(
            String accountId, String status, @Nullable String stopReason, long stateVersion) {}

    public static final class AssignmentsRemain extends BusinessException {
        private static final long serialVersionUID = 1L;
        public final long remainingCount;

        AssignmentsRemain(long count) {
            super(ACC_OPERATOR_ASSIGNMENT_REMAINS);
            remainingCount = count;
        }
    }

    public Result execute(StaffActor actor, Scope scope, String accountId, long expectedVersion, boolean stop) {
        String id = StaffContacts.requestId(accountId);
        if (expectedVersion < 0 || expectedVersion > 9007199254740991L) {
            throw ACC_INVALID_REQUEST.failure();
        }
        var manager = access.require(actor, scope.manager);
        // 대상 관할부터 한정한다. 중앙에서는 모든 지자체 MASTER에 교체·재발급을 안내한다.
        var role = jdbc.sql("""
                SELECT role_code FROM account WHERE account_id=?
                AND (tenant_id IS NOT DISTINCT FROM ? OR (? AND role_code='TENANT_MASTER'))
                """)
                .param(id)
                .param(manager.tenantId())
                .param(scope == Scope.CENTRAL)
                .query(String.class)
                .optional()
                .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
        if (scope != Scope.OPS && (role.equals("CENTRAL_MASTER") || role.equals("TENANT_MASTER"))) {
            throw ACC_CHANGE_NOT_ALLOWED.failure();
        }
        if (!scope.manages(role)) throw ACC_ACCOUNT_NOT_FOUND.failure();
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) access.require(manager, scope.manager);
            var before = target(manager, id, role, expectedVersion, stop, false);
            if (stop) {
                if (!sessions.prepare(before)) continue;
            } else if (scope == Scope.LOCAL) access.manage(Objects.requireNonNull(manager.tenantId()));

            var result = Objects.requireNonNull(tx.execute(transaction -> {
                access.require(manager, scope.manager);
                var locked = target(manager, id, role, expectedVersion, stop, true);
                // 로그인과 경합했으면 최신 세션을 원본 확인 대상으로 지정한 뒤 다시 잠근다.
                if (stop && before.recordNo() != locked.recordNo()) return Optional.<Result>empty();
                var now = clock.instant();
                String next = stop ? "STOPPED" : "ACTIVE";
                String reason = stop ? "ADMIN" : null;
                int changed = jdbc.sql("""
                        UPDATE account SET status=?, stop_reason=?, state_version=state_version+1
                        WHERE account_id=? AND role_code=? AND tenant_id IS NOT DISTINCT FROM ?
                        AND state_version=? AND status=? AND stop_reason IS NOT DISTINCT FROM ?
                        """)
                        .param(next)
                        .param(reason)
                        .param(id)
                        .param(role)
                        .param(manager.tenantId())
                        .param(expectedVersion)
                        .param(locked.status())
                        .param(locked.stopReason())
                        .update();
                if (changed != 1) throw ACC_STATE_VERSION_MISMATCH.failure();
                if (stop) sessions.end(locked, now);
                events.changed(
                        manager, id, role, manager.tenantId(), stop ? "ACCOUNT_STOPPED" : "ACCOUNT_RESUMED", now);
                return Optional.of(new Result(id, next, reason, expectedVersion + 1));
            }));
            if (result.isPresent()) return result.get();
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private SessionState target(StaffActor manager, String id, String role, long version, boolean stop, boolean lock) {
        var target = store.find(id, lock)
                .filter(row -> row.roleCode().equals(role) && Objects.equals(manager.tenantId(), row.tenantId()))
                .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
        if ("TERMINATED".equals(target.stopReason())) throw ACC_ACCOUNT_TERMINATED.failure();
        if (stop ? !target.status().equals("ACTIVE") : !"ADMIN".equals(target.stopReason())) {
            throw ACC_STATE_NOT_ALLOWED.failure();
        }
        if (version != target.stateVersion()) throw ACC_STATE_VERSION_MISMATCH.failure();
        if (stop && role.equals("ACCOUNT_OPERATOR")) {
            // F-ACC-31 배정과 같은 계정 행을 잠근 뒤 열린 건을 다시 센다.
            long count = jdbc.sql("SELECT count(*) FROM manual_check WHERE assignee_id=? AND status='OPEN'")
                    .param(id)
                    .query(Long.class)
                    .single();
            if (count > 0) throw new AssignmentsRemain(count);
        }
        return target;
    }
}
