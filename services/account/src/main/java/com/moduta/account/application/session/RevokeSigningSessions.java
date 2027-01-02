package com.moduta.account.application.session;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.domain.SessionStore;
import com.moduta.common.persistence.DatabaseTime;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-19 서명 공개키 제공. 긴급 폐기 시 지정 시각 이전의 세션만 종료한다. */
@Service
@RequiredArgsConstructor
public class RevokeSigningSessions {
    private final SessionStore sessions;
    private final TransactionTemplate tx;
    private final SessionReplica cache;
    private final DatabaseTime time;
    private final SessionTermination termination;

    public void execute(Instant requested) {
        if (requested.isAfter(time.now())) throw new IllegalArgumentException("폐기 시각은 현재보다 늦을 수 없습니다.");
        var cutoff = tx.execute(status -> sessions.beginRevocation(requested));
        while (true) {
            var ids = sessions.before(cutoff);
            if (ids.isEmpty()) {
                sessions.completeRevocation(cutoff);
                return;
            }
            for (var id : ids) {
                var previous = sessions.find(id, false).orElseThrow();
                // 다른 pod가 이미 처리했거나 같은 계정에 새 로그인이 들어오면 순번을 다시 대조한다.
                if (!cache.prepare(id, previous.recordNo() + 1)) {
                    if (sessions.find(id, false).orElseThrow().recordNo() != previous.recordNo()) continue;
                    throw new IllegalStateException("세션 종료 준비 실패");
                }
                boolean revoked = Boolean.TRUE.equals(tx.execute(status -> {
                    var locked = sessions.find(id, true).orElseThrow();
                    if (locked.recordNo() != previous.recordNo()) return false;
                    var endedAt = time.now();
                    if (!sessions.revoke(locked, cutoff, endedAt)) return false;
                    termination.ended(locked, endedAt, "SIGNING_KEY_REVOKED");
                    return true;
                }));
                if (revoked) {
                    var now = sessions.find(id, false).orElseThrow();
                    cache.publish(now.current(time.now()));
                }
            }
        }
    }
}
