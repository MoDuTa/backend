package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.domain.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.*;

/** F-ACC-09 시민 회원 탈퇴. 준비한 순번의 원본 변경과 사본 반영 작업을 함께 기록한다. */
@Component
@RequiredArgsConstructor
class WithdrawalSessions {
    private final JdbcClient jdbc;
    private final SessionTermination termination;

    void restrict(SessionState state, Instant now) {
        change(state, now, "WITHDRAWING", "RESTRICT");
    }

    void restore(SessionState state, Instant now) {
        change(state, now, "ACTIVE", "RESTORE");
    }

    private void change(SessionState state, Instant now, String status, String operation) {
        jdbc.sql("UPDATE account SET status=?,record_no=record_no+1 WHERE account_id=?")
                .params(status, state.accountId())
                .update();
        jdbc.sql("""
            WITH changed AS (
                UPDATE login_session SET record_no=? WHERE account_id=? AND session_version=?
                RETURNING account_id,record_no,session_id,session_version
            )
            INSERT INTO session_sync(account_id,record_no,session_id,session_version,operation,next_attempt_at)
            SELECT account_id,record_no,session_id,session_version,?,? FROM changed
            """)
                .params(state.recordNo() + 1, state.accountId(), state.sessionVersion(), operation, Timestamp.from(now))
                .update();
    }

    void end(SessionState state, Instant now) {
        if (state.sessionId() != null) termination.endPrepared(state, now, "WITHDRAWAL_CONFIRMED");
        jdbc.sql("""
            UPDATE account SET status='WITHDRAWN',withdrawn_at=?,login_id=NULL,password_hash=NULL,joined_at=NULL,
             credential_version=credential_version+1 WHERE account_id=?
            """).params(Timestamp.from(now), state.accountId()).update();
    }
}
