package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.domain.*;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-17·25 배송기사 계정 중지와 결과 재확인. B.1의 원본 확인 표시와 세션 동기화. */
@Component
@RequiredArgsConstructor
class DriverStopSessions {
    private final SessionStore sessions;
    private final SessionSyncStore sync;
    private final SessionTermination termination;
    private final SessionReplica cache;
    private final JdbcClient jdbc;

    SessionState driver(String tenant, String id, boolean lock) {
        return sessions.findDriver(tenant, id, lock)
                .filter(s -> tenant.equals(s.tenantId()) && "DRIVER".equals(s.roleCode()))
                .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
    }

    boolean prepare(SessionState state) {
        return state.sessionId() == null || termination.prepare(state);
    }

    void change(SessionState state, String status, Instant now) {
        String tenant = java.util.Objects.requireNonNull(state.tenantId());
        boolean stop = status.equals("STOPPED");
        int count = jdbc.sql("""
            UPDATE account SET status=?, stop_reason=?, state_version=state_version+1
            WHERE tenant_id=? AND account_id=? AND role_code='DRIVER' AND status=? AND record_no=?
            """)
                .param(status)
                .param(stop ? "ADMIN" : null)
                .params(tenant, state.accountId(), state.status(), state.recordNo())
                .update();
        if (count != 1) throw ACC_STATE_NOT_ALLOWED.failure();
        if (state.sessionId() == null) return;
        if (stop) {
            termination.endPrepared(state, now, "STOP_CONFIRMED");
            return;
        }
        long no = state.recordNo() + 1;
        jdbc.sql("UPDATE account SET record_no=? WHERE account_id=? AND tenant_id=?")
                .params(no, state.accountId(), tenant)
                .update();
        if (jdbc.sql("UPDATE login_session SET record_no=? WHERE account_id=? AND tenant_id=? AND session_id=?")
                        .params(no, state.accountId(), tenant, state.sessionId())
                        .update()
                != 1) throw ACC_SESSION_SYNC_FAILED.failure();
        jdbc.sql("""
            INSERT INTO session_sync(account_id,record_no,session_id,session_version,operation,next_attempt_at)
            VALUES (?,?,?,?,?,?)
            """)
                .params(
                        state.accountId(),
                        no,
                        state.sessionId(),
                        state.sessionVersion(),
                        status.equals("STOPPING") ? "RESTRICT" : "RESTORE",
                        Timestamp.from(now.plusSeconds(10)))
                .update();
    }

    void publish(SessionState before, Instant now) {
        if (before.sessionId() == null) return;
        try {
            var current = sessions.findDriver(
                            java.util.Objects.requireNonNull(before.tenantId()), before.accountId(), false)
                    .orElseThrow();
            if (cache.publish(current.current(now)) != SessionReplica.Write.NEWER)
                sync.applied(before.accountId(), before.recordNo() + 1, now);
        } catch (DataAccessException ignored) {
            // 커밋한 session_sync를 F-ACC-20에서 다시 처리한다.
        }
    }
}
