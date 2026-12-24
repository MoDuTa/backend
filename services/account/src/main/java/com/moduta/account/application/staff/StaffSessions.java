package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.domain.SessionState;
import com.moduta.account.domain.SessionStore;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** F-ACC-13 관리자 계정 변경, F-ACC-16 배송기사 임시 비밀번호 재발급. 계정 잠금 전 원본 확인 표시가 필요하다. */
@Component
@RequiredArgsConstructor
public class StaffSessions {
    private final SessionStore store;
    private final SessionReplica replica;
    private final SessionTermination termination;

    public void prepare(SessionState before) {
        if (before.sessionId() == null) return;
        try {
            if (!replica.prepare(before.accountId(), before.recordNo() + 1)) throw ACC_SESSION_SYNC_FAILED.failure();
        } catch (DataAccessException e) {
            throw ACC_SESSION_SYNC_FAILED.failure();
        }
    }

    public void end(SessionState locked, Instant now) {
        if (locked.sessionId() == null) return;
        if (!store.revoke(locked, now.plusSeconds(1), now)) throw ACC_SESSION_SYNC_FAILED.failure();
        termination.ended(locked, now, "REISSUE");
    }
}
