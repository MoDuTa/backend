package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-13 관리자 계정 변경, F-ACC-16 배송기사 임시 비밀번호 재발급. */
@Service
@RequiredArgsConstructor
public class ReissueStaffPassword {
    private final StaffAccess access;
    private final StaffContacts contacts;
    private final StaffSessions sessions;
    private final SessionStore store;
    private final SessionReplica replica;
    private final StaffEvents events;
    private final PersonalData data;
    private final Passwords passwords;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final DatabaseTime time;

    public enum Scope {
        LOCAL("TENANT_MASTER"),
        DRIVER("TENANT_MASTER"),
        CENTRAL("CENTRAL_MASTER"),
        MASTER("ROOT"),
        OPERATOR("ROOT");
        final String manager;

        Scope(String manager) {
            this.manager = manager;
        }

        boolean permits(String role) {
            return switch (this) {
                case LOCAL -> "TENANT_GENERAL".equals(role);
                case DRIVER -> "DRIVER".equals(role);
                case CENTRAL ->
                    Set.of("CENTRAL_GENERAL", "TENANT_MASTER", "BILLING_OPERATOR")
                            .contains(role);
                case MASTER -> "CENTRAL_MASTER".equals(role);
                case OPERATOR -> "ACCOUNT_OPERATOR".equals(role);
            };
        }
    }

    public record Command(
            String changeRequestId, String action, @Nullable String newName, String reason) {
        @Override
        public String toString() {
            return "Reissue[redacted]";
        }
    }

    public record Result(
            String result,
            String accountId,
            String loginId,
            String name,
            @Nullable String temporaryPassword,
            @Nullable OffsetDateTime temporaryExpiresAt,
            boolean isPasswordWithheld) {
        @Override
        public String toString() {
            return "Reissue[" + result + "]";
        }
    }

    private record Request(
            StaffActor actor,
            Scope scope,
            String target,
            String id,
            String action,
            @Nullable String name,
            String reason,
            String hash) {
        String function() {
            return scope == Scope.DRIVER ? "F-ACC-16" : "F-ACC-13";
        }

        @Override
        public String toString() {
            return "StaffChange[redacted]";
        }
    }

    private record Saved(Result result, long version) {}

    public Result execute(StaffActor actor, Scope scope, @Nullable String id, Command command) {
        access.require(actor, scope.manager);
        var request = validate(actor, scope, id, command);
        var before = target(request, false);
        var prior = prior(request, before);
        if (prior.isPresent()) return prior.get();
        checkAllowed(request, before);
        if (scope == Scope.LOCAL || scope == Scope.DRIVER) access.manage(Objects.requireNonNull(actor.tenantId()));
        for (int attempt = 0; attempt < 3; attempt++) {
            var snapshot = before;
            if (sessions.prepare(snapshot)) {
                var saved = Objects.requireNonNull(tx.execute(status -> change(request, snapshot)));
                if (saved.isPresent()) return reveal(request, saved.get(), snapshot);
            }
            // B.1 준비 거절과 확정 직전 충돌 모두 같은 요청의 결과부터 다시 대조한다.
            access.require(actor, scope.manager);
            before = target(request, false);
            var existing = prior(request, before);
            if (existing.isPresent()) return existing.get();
            if (before.credentialVersion() != snapshot.credentialVersion()) throw ACC_REISSUE_IN_PROGRESS.failure();
            checkAllowed(request, before);
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private Request validate(StaffActor actor, Scope scope, @Nullable String target, Command c) {
        String key = StaffContacts.requestId(c.changeRequestId());
        if (scope == Scope.MASTER) {
            target = jdbc.sql("SELECT account_id FROM account WHERE role_code='CENTRAL_MASTER' AND tenant_id IS NULL")
                    .query(String.class)
                    .optional()
                    .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
        }
        if (target == null
                || target.length() != 36
                || c.reason() == null
                || !c.reason().strip().matches("[^\\p{Cntrl}]{5,200}")) throw ACC_INVALID_REQUEST.failure();
        boolean replace = "REPLACE".equals(c.action());
        if ((replace && (scope == Scope.DRIVER || scope == Scope.OPERATOR))
                || (!replace && (!"REISSUE".equals(c.action()) || c.newName() != null)))
            throw ACC_INVALID_REQUEST.failure();
        String name = replace ? StaffContacts.name(c.newName()) : null;
        String reason = c.reason().strip();
        target = StaffContacts.requestId(target);
        String hash = data.digest(
                "identity", data.version("identity"), target, c.action(), Objects.toString(name, ""), reason);
        return new Request(actor, scope, target, key, c.action(), name, reason, hash);
    }

    private SessionState target(Request r, boolean lock) {
        var state = store.find(r.target(), lock).orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
        if (!r.scope().permits(state.roleCode())
                || (r.scope() != Scope.CENTRAL && !Objects.equals(r.actor().tenantId(), state.tenantId())))
            throw ACC_ACCOUNT_NOT_FOUND.failure();
        return state;
    }

    private void checkAllowed(Request r, SessionState s) {
        if ("BILLING_OPERATOR".equals(s.roleCode()) && "REPLACE".equals(r.action()))
            throw ACC_BILLING_OPERATOR_REPLACE_DENIED.failure();
        if ("STOPPING".equals(s.status())) throw ACC_DRIVER_STOP_IN_PROGRESS.failure();
        if ("TERMINATED".equals(s.stopReason())
                || (s.tenantId() != null
                        && jdbc.sql("SELECT ended_at IS NOT NULL FROM tenant_followup WHERE tenant_id=?")
                                .param(s.tenantId())
                                .query(Boolean.class)
                                .optional()
                                .orElse(false))) throw ACC_ACCOUNT_TERMINATED.failure();
        if (!"ACTIVE".equals(s.status())) throw ACC_STATE_NOT_ALLOWED.failure();
        if (jdbc.sql(
                        "SELECT EXISTS (SELECT FROM staff_request WHERE target_id=? AND status='PENDING' AND action IN ('REPLACE','REISSUE'))")
                .param(s.accountId())
                .query(Boolean.class)
                .single()) throw ACC_REISSUE_IN_PROGRESS.failure();
    }

    private boolean matches(Request r, String previous) {
        if (r.hash().equals(previous)) return true;
        return data.identityKeyVersions().stream()
                .filter(v -> v != data.version("identity"))
                .anyMatch(v -> previous.equals(data.digest(
                        "identity", v, r.target(), r.action(), Objects.toString(r.name(), ""), r.reason())));
    }

    private Optional<Result> prior(Request r, SessionState target) {
        return jdbc.sql("""
            SELECT action,target_id,input_hash,status FROM staff_request WHERE function_code=? AND actor_id=? AND request_id=?
            """)
                .params(r.function(), r.actor().id(), r.id())
                .query((rs, n) -> {
                    if (!r.action().equals(rs.getString(1))
                            || !r.target().equals(rs.getString(2))
                            || !matches(r, rs.getString(3))) throw ACC_REQUEST_CONFLICT.failure();
                    String state = switch (rs.getString(4)) {
                        case "DONE" -> "DONE";
                        case "PENDING" -> "PROCESSING";
                        default -> throw ACC_RESULT_UNCONFIRMED.failure();
                    };
                    return response(target, state, null, null, false);
                })
                .optional();
    }

    private Result response(
            SessionState target, String result, @Nullable String password, @Nullable Instant expiry, boolean withheld) {
        String login = jdbc.sql("SELECT login_id FROM account WHERE account_id=? AND tenant_id IS NOT DISTINCT FROM ?")
                .param(target.accountId())
                .param(target.tenantId())
                .query(String.class)
                .single();
        return new Result(
                result,
                target.accountId(),
                login,
                contacts.current(target.accountId(), target.tenantId()).name(),
                password,
                expiry == null ? null : expiry.atOffset(ZoneOffset.ofHours(9)),
                withheld);
    }

    private Optional<Saved> change(Request r, SessionState before) {
        // S6 결과 조회와 같은 순서로 잠가 계정 행을 기다리는 동안에도 같은 변경은 처리 중으로 보인다.
        jdbc.sql("SELECT pg_advisory_xact_lock(2123,hashtext(?))")
                .param(FindStaffRequest.operationKey(
                        r.actor().id(), r.id(), r.action(), r.scope() == Scope.MASTER ? null : r.target()))
                .query()
                .singleRow();
        // 요청끼리는 결과를 공유한다. 다른 요청으로 같은 계정을 동시에 바꾸려는 경우에는 기다리지 않는다.
        jdbc.sql("SELECT pg_advisory_xact_lock(2113,hashtext(?))")
                .param(r.actor().id() + ":" + r.id())
                .query()
                .singleRow();
        var issuerExpiry = access.requireSession(r.actor(), r.scope().manager);
        var existing = prior(r, before);
        if (existing.isPresent()) return Optional.of(new Saved(existing.get(), 0));
        if (!jdbc.sql("SELECT pg_try_advisory_xact_lock(2116,hashtext(?))")
                .param(r.target())
                .query(Boolean.class)
                .single()) throw ACC_REISSUE_IN_PROGRESS.failure();
        var locked = target(r, true);
        checkAllowed(r, locked);
        if (locked.credentialVersion() != before.credentialVersion()) throw ACC_REISSUE_IN_PROGRESS.failure();
        if (locked.recordNo() != before.recordNo()) return Optional.empty();
        String password = "Tq4!" + data.randomToken(15);
        String hash = passwords.hash(password);
        Instant now = time.now(), expiry = now.plus(Duration.ofDays(7));
        if (!now.isBefore(issuerExpiry)) throw ACC_REQUESTER_INVALID.failure();
        sessions.end(locked, now);
        if (r.name() != null) contacts.replace(r.target(), locked.roleCode(), locked.tenantId(), r.name(), null, now);
        if (jdbc.sql("""
                UPDATE account SET password_hash=?,is_change_required=true,temporary_expires_at=?,credential_version=credential_version+1
                WHERE account_id=? AND tenant_id IS NOT DISTINCT FROM ? AND status='ACTIVE' AND credential_version=?
                """)
                        .params(hash, Timestamp.from(expiry), r.target())
                        .param(locked.tenantId())
                        .param(locked.credentialVersion())
                        .update()
                != 1) throw ACC_STATE_NOT_ALLOWED.failure();
        jdbc.sql("""
            INSERT INTO staff_request(action,actor_id,tenant_id,request_id,input_hash,target_id,status,result_code,function_code)
            VALUES (?,?,?,?,?,?,'DONE','DONE',?)
            """)
                .params(r.action(), r.actor().id())
                .param(locked.tenantId())
                .params(r.id(), r.hash(), r.target(), r.function())
                .update();
        events.audit(
                r.actor(),
                r.target(),
                locked.tenantId(),
                r.name() == null ? "PASSWORD_REISSUED" : "ACCOUNT_REPLACED",
                auditReason(r),
                now);
        return Optional.of(
                new Saved(response(locked, "DONE", password, expiry, false), locked.credentialVersion() + 1));
    }

    // 자유 입력은 최초 입력 대조값에만 포함한다. 감사 수집처에는 개인정보가 없는 사유만 보낸다.
    private static String auditReason(Request r) {
        if (r.name() != null) return "담당자 교체";
        String reason = r.reason();
        if (reason.contains("탈취") || reason.contains("유출") || reason.contains("해킹") || reason.contains("도용"))
            return "계정 보안";
        if (reason.contains("만료")) return "임시 비밀번호 만료";
        if (reason.contains("분실")) return "비밀번호 분실";
        return "기타 재발급 요청";
    }

    private Result reveal(Request r, Saved saved, SessionState before) {
        var value = saved.result();
        if (value.temporaryPassword() == null) return value;
        // 변경은 이미 확정됐다. 사본 반영 실패나 추가 변경이 있으면 비밀번호만 숨긴다.
        try {
            var current = store.find(r.target(), false).orElseThrow();
            boolean ended = before.sessionId() == null
                    || replica.publish(current.current(time.now())) != SessionReplica.Write.NEWER;
            if (before.sessionId() != null)
                current = store.find(r.target(), false).orElseThrow();
            if (ended
                    && current.sessionId() == null
                    && "ACTIVE".equals(current.status())
                    && current.changeRequired()
                    && current.credentialVersion() == saved.version()) return value;
        } catch (DataAccessException | NoSuchElementException e) {
            // session_sync가 원본의 최종 상태를 반영한다.
        }
        return new Result(value.result(), value.accountId(), value.loginId(), value.name(), null, null, true);
    }
}
