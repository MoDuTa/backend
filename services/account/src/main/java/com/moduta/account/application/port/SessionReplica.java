package com.moduta.account.application.port;

import com.moduta.account.domain.SessionState.Snapshot;
import java.time.Instant;

/** F-ACC-20 세션·계정 상태 확인. 새 순번과 이미 반영된 같은 순번을 구분한다. */
public interface SessionReplica {
    enum Write {
        APPLIED,
        CURRENT,
        NEWER
    }

    boolean prepare(String id, long no);

    Write publish(Snapshot snapshot);

    long staleMarker(String id, Instant cutoff);
}
