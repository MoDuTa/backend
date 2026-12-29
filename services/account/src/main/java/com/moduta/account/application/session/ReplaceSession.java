package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.domain.*;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-03 로그인. Redis 표시 후 계정 잠금 안에서 자격·세대·기록 순번을 다시 대조한다. */
@Component
@RequiredArgsConstructor
public class ReplaceSession {
    private final Clock clock;
    private final SessionStore store;
    private final SessionReplica cache;
    private final TransactionTemplate tx;
    private final LoginAudit audit;
    private final SessionTermination termination;

    SessionState state(SessionStore.Credential credential, boolean lock) {
        var state = store.find(credential.accountId(), lock).orElseThrow(ACC_CREDENTIAL_CHANGED::failure);
        if (credential.version() != state.credentialVersion()) throw ACC_CREDENTIAL_CHANGED.failure();
        if (credential.driverTenantId() != null
                && (!"DRIVER".equals(state.roleCode())
                        || !credential.driverTenantId().equals(state.tenantId())))
            throw ACC_CREDENTIAL_CHANGED.failure();
        if (state.status().equals("WITHDRAWING")) throw ACC_WITHDRAWAL_IN_PROGRESS.failure();
        state.requireLogin(clock.instant());
        return state;
    }

    boolean replace(
            SessionStore.Credential credential,
            SessionState before,
            SessionStore.Replacement replacement,
            boolean autoLogin,
            Runnable checkUnderLock) {
        try {
            if (!cache.prepare(before.accountId(), before.recordNo() + 1)) return false;
        } catch (DataAccessException ex) {
            throw ACC_SESSION_SYNC_FAILED.failure();
        }
        return Boolean.TRUE.equals(tx.execute(status -> {
            var locked = state(credential, true);
            if (locked.recordNo() != before.recordNo() || locked.sessionVersion() != before.sessionVersion())
                return false;
            checkUnderLock.run();
            termination.ended(locked, clock.instant(), "NEW_LOGIN");
            if (autoLogin) store.replace(locked, replacement, true);
            else store.replace(locked, replacement);
            audit.record(locked, clock.instant());
            return true;
        }));
    }

    SessionState.Snapshot confirm(SessionStore.Credential credential, String sid, long version) {
        var current = state(credential, false);
        var result = current.check(sid, version, clock.instant());
        if (!"VALID".equals(result.result())) throw ACC_SESSION_NOT_ISSUED.failure();
        return result;
    }
}
