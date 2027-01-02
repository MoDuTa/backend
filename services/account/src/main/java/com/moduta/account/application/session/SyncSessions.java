package com.moduta.account.application.session;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** F-ACC-20 세션·계정 상태 확인. 실패 건과 재확인 건 모두 현재 세션만 재구성한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class SyncSessions {
    private final Clock clock;
    private final DatabaseTime time;
    private final SessionSyncStore jobs;
    private final SessionStore sessions;
    private final SessionReplica cache;

    public void execute() {
        for (var job : jobs.due(clock.instant())) {
            var current = sessions.find(job.accountId(), false).orElse(null);
            if (current == null || current.recordNo() < job.no()) continue;
            boolean applied = false;
            try {
                var result = cache.publish(current.current(time.now()));
                // 더 큰 표시는 아직 미확정일 수 있으므로 확정된 사본을 확인할 때까지 재시도한다.
                applied = result != SessionReplica.Write.NEWER;
            } catch (DataAccessException ex) {
                log.warn("세션 사본 반영 지연. 다음 실행에서 재시도합니다.");
            }
            jobs.finish(job, applied, clock.instant());
        }
    }
}
