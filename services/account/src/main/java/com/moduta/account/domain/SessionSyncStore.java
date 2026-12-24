package com.moduta.account.domain;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-ACC-20 세션·계정 상태 확인. 부록 B.1의 미반영 건과 성공 후 재확인을 같은 순번으로 마감한다. */
@Repository
@RequiredArgsConstructor
public class SessionSyncStore {
    private final JdbcClient jdbc;

    public record Job(String accountId, long no, boolean recheck) {}

    public List<Job> due(Instant now) {
        return jdbc.sql("""
                SELECT account_id,record_no,applied_at IS NOT NULL FROM session_sync
                WHERE verified_at IS NULL AND (next_attempt_at<=? OR recheck_at<=?)
                ORDER BY coalesce(next_attempt_at,recheck_at),account_id,record_no LIMIT 100
                """)
                .params(Timestamp.from(now), Timestamp.from(now))
                .query((r, i) -> new Job(r.getString(1), r.getLong(2), r.getBoolean(3)))
                .list();
    }

    public void applied(String id, long no, Instant time) {
        var now = Timestamp.from(time);
        jdbc.sql("""
                UPDATE session_sync SET attempted_at=?,attempt_count=attempt_count+1,applied_at=?,next_attempt_at=null,recheck_at=?
                WHERE account_id=? AND record_no=? AND applied_at IS NULL
                """)
                .params(now, now, Timestamp.from(time.plusSeconds(60)), id, no)
                .update();
    }

    public void finish(Job job, boolean success, Instant time) {
        if (success && !job.recheck()) {
            applied(job.accountId(), job.no(), time);
            return;
        }
        var now = Timestamp.from(time);
        if (job.recheck()) {
            jdbc.sql("""
                    UPDATE session_sync SET attempted_at=?,attempt_count=attempt_count+1,
                      verified_at=CASE WHEN ? THEN ?::timestamptz ELSE NULL END, recheck_at=CASE WHEN ? THEN recheck_at ELSE ? END
                    WHERE account_id=? AND record_no=? AND verified_at IS NULL AND recheck_at<=?
                    """)
                    .params(
                            now,
                            success,
                            now,
                            success,
                            Timestamp.from(time.plusSeconds(10)),
                            job.accountId(),
                            job.no(),
                            now)
                    .update();
        } else {
            jdbc.sql("""
                    UPDATE session_sync SET attempted_at=?,attempt_count=attempt_count+1,next_attempt_at=?
                    WHERE account_id=? AND record_no=? AND applied_at IS NULL AND next_attempt_at<=?
                    """)
                    .params(now, Timestamp.from(time.plusSeconds(10)), job.accountId(), job.no(), now)
                    .update();
        }
    }
}
