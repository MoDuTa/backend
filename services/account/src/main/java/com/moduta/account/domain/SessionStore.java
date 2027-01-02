package com.moduta.account.domain;

import java.sql.*;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-ACC-03 로그인과 F-ACC-20 세션·계정 상태 확인의 원본. */
@Repository
@RequiredArgsConstructor
public class SessionStore {
    private final JdbcClient jdbc;

    public record Credential(
            String accountId,
            String hash,
            long version,
            @Nullable String driverTenantId) {
        public Credential(String accountId, String hash, long version) {
            this(accountId, hash, version, null);
        }

        @Override
        public String toString() {
            return "Credential[redacted]";
        }
    }

    public Optional<Credential> citizen(String loginId) {
        return jdbc.sql(
                        "SELECT account_id,password_hash,credential_version FROM account WHERE login_id=? AND role_code='CITIZEN' AND status IN ('ACTIVE','WITHDRAWING') AND password_hash IS NOT NULL")
                .param(loginId)
                .query((rs, n) -> new Credential(rs.getString(1), rs.getString(2), rs.getLong(3)))
                .optional();
    }

    public Optional<Credential> driver(String loginId) {
        return jdbc.sql("""
                SELECT account_id, password_hash, credential_version, tenant_id FROM account
                WHERE login_id=? AND role_code='DRIVER' AND password_hash IS NOT NULL
                  AND login_id ~ ('^drv_' || tenant_id || '_[0-9]{4,}$')
                """)
                .param(loginId)
                .query((rs, n) -> new Credential(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getString(4)))
                .optional();
    }

    public Optional<Credential> admin(String loginId) {
        return jdbc.sql("""
                SELECT account_id, password_hash, credential_version FROM account
                WHERE login_id=? AND role_code NOT IN ('CITIZEN','DRIVER') AND password_hash IS NOT NULL
                """)
                .param(loginId)
                .query((rs, n) -> new Credential(rs.getString(1), rs.getString(2), rs.getLong(3)))
                .optional();
    }

    private static @Nullable Instant time(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public Optional<SessionState> find(String id, boolean lock) {
        return find(id, null, lock);
    }

    public Optional<SessionState> findDriver(String tenant, String id, boolean lock) {
        return find(id, tenant, lock);
    }

    private Optional<SessionState> find(String id, @Nullable String driverTenant, boolean lock) {
        String scope = driverTenant == null ? "" : " AND a.tenant_id=:tenant AND a.role_code='DRIVER'";
        var query = jdbc.sql("""
                SELECT a.*, s.session_id, s.absolute_expires_at, s.login_state_version, t.is_ready_confirmed,t.ended_at AS tenant_ended
                FROM account a LEFT JOIN login_session s ON s.account_id=a.account_id AND s.session_version=a.session_version
                LEFT JOIN tenant_followup t ON t.tenant_id=a.tenant_id WHERE a.account_id=:id
                """ + scope + (lock ? " FOR UPDATE OF a" : "")).param("id", id);
        if (driverTenant != null) query.param("tenant", driverTenant);
        return query.query((r, n) -> SessionState.builder()
                        .accountId(r.getString("account_id"))
                        .roleCode(r.getString("role_code"))
                        .tenantId(r.getString("tenant_id"))
                        .status(r.getTimestamp("tenant_ended") == null ? r.getString("status") : "STOPPED")
                        .stopReason(r.getTimestamp("tenant_ended") == null ? r.getString("stop_reason") : "TERMINATED")
                        .changeRequired(r.getBoolean("is_change_required"))
                        .temporaryExpiresAt(time(r, "temporary_expires_at"))
                        .ready(r.getBoolean("is_ready_confirmed"))
                        .versions(SessionState.Versions.builder()
                                .credential(r.getLong("credential_version"))
                                .state(r.getLong("state_version"))
                                .session(r.getLong("session_version"))
                                .recordNo(r.getLong("record_no"))
                                .build())
                        .login(new SessionState.Login(
                                r.getString("session_id"),
                                time(r, "absolute_expires_at"),
                                r.getObject("login_state_version", Long.class)))
                        .build())
                .optional();
    }

    public record Replacement(String sessionId, String refreshHash, Instant now, Instant expiry) {
        @Override
        public String toString() {
            return "Replacement[redacted]";
        }
    }

    public void replace(SessionState old, Replacement value) {
        replace(old, value, false);
    }

    public void replace(SessionState old, Replacement value, boolean autoLogin) {
        var sessionId = value.sessionId();
        var now = value.now();
        long version = old.sessionVersion() + 1;
        long no = old.recordNo() + 1;
        jdbc.sql("UPDATE account SET session_version=?, record_no=? WHERE account_id=?")
                .params(version, no, old.accountId())
                .update();
        jdbc.sql("""
                INSERT INTO login_session(account_id,tenant_id,session_id,session_version,record_no,login_state_version,
                refresh_hash,login_at,absolute_expires_at,is_auto_login)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT (account_id) DO UPDATE SET session_id=excluded.session_id,session_version=excluded.session_version,
                record_no=excluded.record_no,login_state_version=excluded.login_state_version,refresh_hash=excluded.refresh_hash,
                login_at=excluded.login_at,absolute_expires_at=excluded.absolute_expires_at,is_auto_login=excluded.is_auto_login,tenant_id=excluded.tenant_id
                """)
                .param(old.accountId())
                .param(old.tenantId())
                .param(sessionId)
                .param(version)
                .param(no)
                .param(old.roleCode().equals("BILLING_OPERATOR") ? old.stateVersion() : null)
                .param(value.refreshHash())
                .param(Timestamp.from(now))
                .param(Timestamp.from(value.expiry()))
                .param(autoLogin)
                .update();
        jdbc.sql("""
                INSERT INTO session_sync(account_id,record_no,session_id,session_version,operation,previous_session_id,previous_version,next_attempt_at)
                VALUES (?,?,?,?,'UPSERT',?,?,?)
                """)
                .params(old.accountId(), no, sessionId, version)
                .param(old.sessionId())
                .param(old.sessionId() == null ? null : old.sessionVersion())
                .param(Timestamp.from(now.plusSeconds(10)))
                .update();
    }

    // 확정하지 못한 표시를 복구할 때만 DB 순번을 올린다. 교체·종료와 경합하면 원본부터 다시 읽는다.
    public boolean promote(SessionState expected, long marker, Instant now) {
        long next = marker + 1;
        int changed = jdbc.sql(
                        "UPDATE account SET record_no=? WHERE account_id=? AND record_no=? AND session_version=?")
                .params(next, expected.accountId(), expected.recordNo(), expected.sessionVersion())
                .update();
        if (changed == 0) return false;
        if (jdbc.sql("UPDATE login_session SET record_no=? WHERE account_id=? AND session_version=?")
                        .params(next, expected.accountId(), expected.sessionVersion())
                        .update()
                != 1) throw AccountError.ACC_SESSION_CHECK_UNAVAILABLE.failure();
        jdbc.sql("""
                INSERT INTO session_sync(account_id,record_no,session_id,session_version,operation,next_attempt_at)
                SELECT account_id,record_no,session_id,session_version,'UPSERT',? FROM login_session WHERE account_id=?
                """)
                .params(Timestamp.from(now.plusSeconds(10)), expected.accountId())
                .update();
        return true;
    }

    // F-ACC-19 두 pod가 같은 폐기 기준을 사용한다. 로그인끼리는 공유 잠금이라 서로 기다리지 않는다.
    private static final String SIGNING_REVOCATION = "signing-key-revocation";

    public void checkRevocation(Instant started) {
        jdbc.sql("SELECT pg_advisory_xact_lock_shared(1901, 1)").query().singleRow();
        var cutoff = jdbc.sql("SELECT cutoff_at FROM cleanup_run WHERE scope_code='SESSION' AND run_id=?")
                .param(SIGNING_REVOCATION)
                .query((r, n) -> r.getTimestamp(1).toInstant())
                .optional();
        if (cutoff.isPresent() && started.isBefore(cutoff.get())) throw AccountError.ACC_SESSION_NOT_ISSUED.failure();
    }

    public Instant beginRevocation(Instant cutoff) {
        // 저장 중인 로그인이 커밋한 다음 기준을 올린다. 이후 들어오는 로그인은 기준을 읽고 저장한다.
        jdbc.sql("SELECT pg_advisory_xact_lock(1901, 1)").query().singleRow();
        return jdbc.sql("""
                INSERT INTO cleanup_run(run_id, scope_code, cutoff_at, remaining_count)
                VALUES (?, 'SESSION', ?, (SELECT count(*) FROM login_session WHERE login_at < ?))
                ON CONFLICT (run_id) DO UPDATE SET cutoff_at=excluded.cutoff_at,
                    remaining_count=excluded.remaining_count, completed_at=NULL
                WHERE cleanup_run.cutoff_at < excluded.cutoff_at
                RETURNING cutoff_at
                """)
                .params(SIGNING_REVOCATION, Timestamp.from(cutoff), Timestamp.from(cutoff))
                .query((r, n) -> r.getTimestamp(1).toInstant())
                .optional()
                .orElseGet(() -> jdbc.sql("SELECT cutoff_at FROM cleanup_run WHERE run_id=?")
                        .param(SIGNING_REVOCATION)
                        .query((r, n) -> r.getTimestamp(1).toInstant())
                        .single());
    }

    public void completeRevocation(Instant cutoff) {
        jdbc.sql("""
                UPDATE cleanup_run SET completed_at=clock_timestamp(),remaining_count=0
                WHERE run_id=? AND cutoff_at=? AND completed_at IS NULL
                """).params(SIGNING_REVOCATION, Timestamp.from(cutoff)).update();
    }

    public java.util.List<String> before(Instant cutoff) {
        return jdbc.sql("SELECT account_id FROM login_session WHERE login_at < ? ORDER BY account_id LIMIT 100")
                .param(Timestamp.from(cutoff))
                .query(String.class)
                .list();
    }

    public boolean revoke(SessionState expected, Instant cutoff, Instant now) {
        String id = expected.accountId();
        int updated = jdbc.sql(
                        "UPDATE account SET session_version=session_version+1,record_no=record_no+1 WHERE account_id=? AND record_no=? AND EXISTS (SELECT 1 FROM login_session WHERE account_id=? AND login_at<?)")
                .params(id, expected.recordNo(), id, Timestamp.from(cutoff))
                .update();
        return finishRevocation(id, updated, now);
    }

    // 일반 종료는 기존 pod가 저장한 login_at이 DB보다 앞서도 준비한 세션만 끝낸다.
    public boolean revokeCurrent(SessionState expected, Instant now) {
        var sessionId = expected.sessionId();
        if (sessionId == null) return false;
        int updated = jdbc.sql("""
                UPDATE account a SET session_version=a.session_version+1, record_no=a.record_no+1
                WHERE a.account_id=? AND a.record_no=? AND a.session_version=?
                  AND EXISTS (SELECT 1 FROM login_session s WHERE s.account_id=a.account_id
                              AND s.session_version=a.session_version AND s.session_id=?)
                """)
                .params(expected.accountId(), expected.recordNo(), expected.sessionVersion(), sessionId)
                .update();
        return finishRevocation(expected.accountId(), updated, now);
    }

    private boolean finishRevocation(String id, int updated, Instant now) {
        if (updated == 0) return false;
        jdbc.sql("""
                INSERT INTO session_sync(account_id,record_no,session_id,session_version,operation,next_attempt_at)
                SELECT a.account_id,a.record_no,s.session_id,s.session_version,'END',? FROM account a JOIN login_session s USING(account_id)
                WHERE a.account_id=?
                """).params(Timestamp.from(now), id).update();
        jdbc.sql("DELETE FROM login_session WHERE account_id=?").param(id).update();
        return true;
    }
}
