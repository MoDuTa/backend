package com.moduta.account.application.signup;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-24 미완료 가입·만료 자료 정리 1단계. 생성 후 24시간이 지난 시민 가입 신청을 정리한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpireSignups {
    private final Clock clock;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SignupAccounts accounts;

    public void execute() {
        var hour = clock.instant().truncatedTo(ChronoUnit.HOURS);
        var cutoff = Timestamp.from(hour);
        var threshold = Timestamp.from(hour.minus(24, ChronoUnit.HOURS));

        // 건별 처리 전에 회차를 커밋한다. 실패 기록 전에 중단돼도 기준 시각과 남은 JOINING 행으로 복구한다.
        jdbc.sql("""
                INSERT INTO cleanup_run(run_id,scope_code,cutoff_at,remaining_count)
                SELECT ?,'SIGNUP',?,count(*) FROM account
                WHERE role_code='CITIZEN' AND status='JOINING' AND created_at<=?
                ON CONFLICT (run_id) DO NOTHING
                """).params("SIGNUP:" + hour, cutoff, threshold).update();

        var runs = jdbc.sql("""
                SELECT run_id FROM cleanup_run
                WHERE scope_code='SIGNUP' AND completed_at IS NULL AND cutoff_at<=?
                ORDER BY cutoff_at,run_id
                """).param(cutoff).query(String.class).list();
        if (runs.isEmpty()) return;

        // 이전 회차의 대상도 이번 정각의 대상에 포함되므로 계정마다 한 번만 시도한다.
        String cursor = "";
        while (true) {
            var ids =
                    jdbc.sql("""
                    SELECT account_id FROM account
                    WHERE role_code='CITIZEN' AND status='JOINING' AND created_at<=? AND account_id>?
                    ORDER BY account_id LIMIT 100
                    """).params(threshold, cursor).query(String.class).list();
            if (ids.isEmpty()) break;
            for (var id : ids) {
                try {
                    tx.executeWithoutResult(s -> discardIfPending(id, threshold));
                } catch (RuntimeException failure) {
                    // 실패한 건은 거래 전체가 되돌아가므로 잔존 건수에 포함된다. 예외 본문은 기록하지 않는다.
                    log.warn(
                            "미완료 가입 정리를 다음 실행에서 재시도합니다. 회차={} 오류={}",
                            hour,
                            failure.getClass().getSimpleName());
                }
            }
            cursor = ids.getLast();
        }
        for (var run : runs) tx.executeWithoutResult(s -> reconcile(run));
    }

    private void discardIfPending(String id, Timestamp threshold) {
        // 가입 완료는 증표부터, 재가입은 기존 계정부터 잠근다. 어느 쪽이든 사용 중인 행은 다음 대조에 맡긴다.
        jdbc.sql("""
                SELECT p.signup_request_id FROM account a JOIN signup_proof p USING(account_id)
                WHERE a.account_id=? AND a.role_code='CITIZEN' AND a.status='JOINING' AND a.created_at<=?
                  AND p.proof_type='PHONE' AND p.status='IN_USE'
                FOR UPDATE OF a,p SKIP LOCKED
                """)
                .params(id, threshold)
                .query(String.class)
                .optional()
                .ifPresent(request -> accounts.discard(id, request, "CLEANUP", true));
    }

    private void reconcile(String run) {
        // 증표 누락·잠금 경합도 미처리다. 재가입이나 가입 완료로 대상에서 빠진 건은 다시 세지 않는다.
        jdbc.sql("""
                UPDATE cleanup_run r SET remaining_count=(
                    SELECT count(*) FROM account WHERE role_code='CITIZEN' AND status='JOINING'
                      AND created_at<=r.cutoff_at - interval '24 hours')
                WHERE run_id=? AND scope_code='SIGNUP' AND completed_at IS NULL
                """).param(run).update();
        jdbc.sql("""
                UPDATE cleanup_run r SET completed_at=clock_timestamp()
                WHERE run_id=? AND scope_code='SIGNUP' AND completed_at IS NULL AND remaining_count=0
                  AND NOT EXISTS (SELECT FROM account WHERE role_code='CITIZEN' AND status='JOINING'
                                  AND created_at<=r.cutoff_at - interval '24 hours')
                """).param(run).update();
    }
}
