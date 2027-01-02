package com.moduta.account.application.signup;

import java.sql.Timestamp;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-24 미완료 가입·만료 자료 정리. 문자 원문과 첫 로그인 확인값을 정리하고 미완료 회차를 복구한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ExpireLookupChallenges {
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    private record Run(String id, Timestamp cutoff) {}

    private record Target(String table, String key, String condition, String change) {
        String eligible() {
            return " FROM " + table + " WHERE expires_at<=:cutoff AND " + condition;
        }
    }

    private static final Target MESSAGE = new Target(
            "phone_challenge",
            "challenge_id",
            "purpose IN ('FIND_ID','RESET','FIRST_LOGIN','CHANGE','RECOVERY') "
                    + "AND (installation_cipher IS NOT NULL OR (message_cipher IS NOT NULL AND invalidated_at IS NULL AND used_at IS NULL))",
            // 설치 자료가 있으면 guard_phone_secret이 미확인 문자도 함께 파기한다. 완료한 인증의 상태는 보존한다.
            "invalidated_at=CASE WHEN installation_cipher IS NULL THEN clock_timestamp() ELSE invalidated_at END,"
                    + "message_cipher=CASE WHEN installation_cipher IS NULL THEN NULL ELSE message_cipher END,"
                    + "installation_cipher=NULL,installation_nonces=NULL");
    private static final Target FIRST_LOGIN = new Target(
            "signup_proof",
            "proof_hash",
            "proof_type='FIRST_LOGIN' AND status IN ('ISSUED','IN_USE')",
            "status='INVALID',pending_cipher=NULL");

    private static final String REMAINING = "SELECT 'MESSAGE' AS kind, challenge_id AS ref" + MESSAGE.eligible()
            + " UNION ALL SELECT 'FIRST_LOGIN', proof_hash" + FIRST_LOGIN.eligible();

    static void discardExpiredMessage(JdbcClient jdbc, String id) {
        jdbc.sql("UPDATE phone_challenge SET " + MESSAGE.change()
                        + " WHERE challenge_id=? AND expires_at<=clock_timestamp() AND " + MESSAGE.condition())
                .param(id)
                .update();
    }

    public void execute() {
        // 파기나 실패 기록 전에 중단돼도 최초 실행의 기준 시각과 미처리 건수가 남는다.
        var cutoff =
                jdbc.sql("SELECT statement_timestamp()").query(Timestamp.class).single();
        String id = "AUTH:" + cutoff.toInstant().truncatedTo(ChronoUnit.HOURS);
        jdbc.sql("""
                INSERT INTO cleanup_run(run_id,scope_code,cutoff_at,remaining_count)
                SELECT :id,'AUTH',:cutoff,count(*) FROM (%s) due
                ON CONFLICT (run_id) DO NOTHING
                """.formatted(REMAINING))
                .param("id", id)
                .param("cutoff", cutoff)
                .update();

        var runs = jdbc.sql("""
                SELECT run_id,cutoff_at FROM cleanup_run
                WHERE scope_code='AUTH' AND completed_at IS NULL AND cutoff_at<=?
                ORDER BY cutoff_at
                """)
                .param(cutoff)
                .query((rs, n) -> new Run(rs.getString(1), rs.getTimestamp(2)))
                .list();
        if (runs.isEmpty()) return;

        // 여러 회차에 걸친 같은 실패 건을 한 번만 시도하고, 완료 여부는 각 회차의 기준으로 대조한다.
        var latest = runs.getLast().cutoff();
        expire(MESSAGE, latest);
        expire(FIRST_LOGIN, latest);
        for (var run : runs) tx.executeWithoutResult(status -> reconcile(run));
    }

    private void expire(Target target, Timestamp cutoff) {
        String key = target.key();
        String select = "SELECT " + key + target.eligible();
        String update = "UPDATE " + target.table() + " SET " + target.change() + " WHERE " + key + " IN (" + select
                + " AND " + key + " IN (:keys) FOR UPDATE SKIP LOCKED)";
        String cursor = "";
        while (true) {
            var keys = jdbc.sql(select + " AND " + key + " > :cursor ORDER BY " + key + " LIMIT 100")
                    .param("cutoff", cutoff)
                    .param("cursor", cursor)
                    .query(String.class)
                    .list();
            if (keys.isEmpty()) return;
            // 각 갱신은 독립 커밋한다. 묶음이 실패하면 한 건씩 처리해 나머지 파기를 보장한다.
            try {
                update(update, cutoff, keys);
            } catch (DataAccessException batchFailure) {
                for (String item : keys) {
                    try {
                        update(update, cutoff, List.of(item));
                    } catch (DataAccessException failure) {
                        // DB 오류 본문에는 원본 행이 들어갈 수 있다. 잔존 건은 회차 대조에서 기록한다.
                        log.warn(
                                "F-ACC-24 {} 정리 실패 ({})",
                                target.table(),
                                failure.getClass().getSimpleName());
                    }
                }
            }
            cursor = keys.getLast();
        }
    }

    private void update(String sql, Timestamp cutoff, List<String> keys) {
        jdbc.sql(sql).param("cutoff", cutoff).param("keys", keys).update();
    }

    private void reconcile(Run run) {
        if (jdbc.sql("""
                SELECT run_id FROM cleanup_run WHERE run_id=? AND scope_code='AUTH'
                AND completed_at IS NULL FOR UPDATE
                """).param(run.id()).query(String.class).optional().isEmpty()) return;

        // 원본에서 다시 구성하므로 실패 기록 전 중단과 재발급·사용·파기를 함께 반영한다.
        jdbc.sql("DELETE FROM auth_cleanup_retry WHERE run_id=?")
                .param(run.id())
                .update();
        jdbc.sql("""
                INSERT INTO auth_cleanup_retry(run_id,target_type,target_hash)
                SELECT :id,kind,encode(sha256(convert_to(:id || ':' || kind || ':' || ref,'UTF8')),'hex')
                FROM (%s) due
                """.formatted(REMAINING))
                .param("id", run.id())
                .param("cutoff", run.cutoff())
                .update();
        jdbc.sql("""
                UPDATE cleanup_run SET remaining_count=pending.n,
                    completed_at=CASE WHEN pending.n=0 AND NOT EXISTS (%s) THEN clock_timestamp() END
                FROM (SELECT count(*) AS n FROM auth_cleanup_retry WHERE run_id=:id) pending
                WHERE run_id=:id AND scope_code='AUTH' AND completed_at IS NULL
                """.formatted(REMAINING))
                .param("id", run.id())
                .param("cutoff", run.cutoff())
                .update();
    }
}
