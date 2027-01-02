package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-03 로그인. Redis 표시 후 계정 잠금 안에서 자격·세대·기록 순번을 다시 대조한다. */
@Component
@RequiredArgsConstructor
public class ReplaceSession {
    private final DatabaseTime time;
    private final LoginTokens tokens;
    private final SessionStore store;
    private final SessionReplica cache;
    private final TransactionTemplate tx;
    private final LoginAudit audit;
    private final SessionTermination termination;

    record Candidate(SessionState state, Instant started) {}

    Candidate candidate(SessionStore.Credential credential, boolean lock) {
        var state = credentialState(credential, lock);
        var started = time.now();
        state.requireLogin(started);
        return new Candidate(state, started);
    }

    private SessionState credentialState(SessionStore.Credential credential, boolean lock) {
        var state = store.find(credential.accountId(), lock).orElseThrow(ACC_CREDENTIAL_CHANGED::failure);
        if (credential.version() != state.credentialVersion()) throw ACC_CREDENTIAL_CHANGED.failure();
        if (credential.driverTenantId() != null
                && (!"DRIVER".equals(state.roleCode())
                        || !credential.driverTenantId().equals(state.tenantId())))
            throw ACC_CREDENTIAL_CHANGED.failure();
        if (state.status().equals("WITHDRAWING")) throw ACC_WITHDRAWAL_IN_PROGRESS.failure();
        return state;
    }

    Optional<LoginTokens.Issued> replace(
            SessionStore.Credential credential, Candidate candidate, boolean autoLogin, Runnable checkUnderLock) {
        var before = candidate.state();
        try {
            if (!cache.prepare(before.accountId(), before.recordNo() + 1)) return Optional.empty();
        } catch (DataAccessException ex) {
            throw ACC_SESSION_SYNC_FAILED.failure();
        }
        return tx.execute(status -> {
            var locked = credentialState(credential, true);
            store.checkRevocation(candidate.started());
            var now = time.now();
            locked.requireLogin(now);
            if (locked.recordNo() != before.recordNo() || locked.sessionVersion() != before.sessionVersion())
                return Optional.empty();
            checkUnderLock.run();
            var issued = tokens.issue(locked, autoLogin, now);
            termination.ended(locked, now, "NEW_LOGIN");
            if (autoLogin) store.replace(locked, issued.session(), true);
            else store.replace(locked, issued.session());
            audit.record(locked, now);
            return Optional.of(issued);
        });
    }

    SessionState.Snapshot confirm(SessionStore.Credential credential, String sid, long version) {
        // 임시 비밀번호는 교체 확정 시점에 판정했다. 반환 직전에는 현재 세션과 계정 상태를 확인한다.
        var current = credentialState(credential, false);
        current.requireLoginStatus();
        var result = current.check(sid, version, time.now());
        if (!"VALID".equals(result.result())) throw ACC_SESSION_NOT_ISSUED.failure();
        return result;
    }
}
