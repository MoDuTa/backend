package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.ACC_SESSION_CHECK_UNAVAILABLE;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.session.dto.*;
import com.moduta.account.application.session.mapper.SessionResultMapper;
import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-20 세션·계정 상태 확인 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CheckSession {
    private final Clock clock;
    private final DatabaseTime time;
    private final SessionStore sessions;
    private final SessionReplica cache;
    private final SessionSyncStore jobs;
    private final TransactionTemplate tx;

    private final SessionResultMapper mapper;

    public CheckSessionResult execute(CheckSessionCommand command) {
        String id = command.getAccountId(), sessionId = command.getSessionId();
        long version = command.getSessionVersion();

        try {
            for (int retry = 0; retry < 3; retry++) {
                var state = sessions.find(id, false).orElse(null);
                if (state == null) return mapper.toResult(SessionState.blocked(id, "ACCOUNT_NOT_FOUND"));
                var result = state.check(sessionId, version, time.now());
                if (!"VALID".equals(result.result())) return mapper.toResult(result);
                long marker;
                try {
                    var write = cache.publish(result);
                    if (write != SessionReplica.Write.NEWER) {
                        jobs.applied(id, state.recordNo(), clock.instant());
                        return mapper.toResult(result);
                    }
                    marker = cache.staleMarker(id, clock.instant().minusSeconds(60));
                } catch (DataAccessException ex) {
                    log.warn("세션 사본 갱신 실패. 원본 판정을 사용합니다.");
                    return mapper.toResult(result);
                }
                if (marker > state.recordNo()) {
                    tx.executeWithoutResult(status -> sessions.promote(state, marker, clock.instant()));
                    continue;
                }
                // 더 높은 확정 순번 또는 진행 중인 표시. 직전 판정을 재사용하지 않는다.
                var current = sessions.find(id, false);
                if (current.isPresent() && current.get().recordNo() != state.recordNo()) continue;
                return mapper.toResult(current.map(row -> row.check(sessionId, version, time.now()))
                        .orElseGet(() -> SessionState.blocked(id, "ACCOUNT_NOT_FOUND")));
            }
        } catch (DataAccessException ex) {
            throw ACC_SESSION_CHECK_UNAVAILABLE.failure();
        }
        throw ACC_SESSION_CHECK_UNAVAILABLE.failure();
    }
}
