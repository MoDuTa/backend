package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.manualcheck.ManualCheckAudit;
import com.moduta.account.application.manualcheck.ManualRecheck;
import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.application.signup.RecheckRestoredMigrations;
import com.moduta.account.application.withdrawal.WithdrawalCheck.Assessment;
import com.moduta.account.domain.SessionState;
import com.moduta.account.domain.SessionStore;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.sql.Timestamp;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-26 시민 탈퇴 결과 재확인 A2. S3 판정과 수동 확인 건의 이력을 함께 마감한다. */
@Component
@RequiredArgsConstructor
public class ManualWithdrawalCheck {
    private final WithdrawalCheck check;
    private final RecheckRestoredMigrations restored;
    private final WithdrawalAttempts attempts;
    private final SessionStore sessions;
    private final SessionTermination termination;
    private final DatabaseTime time;
    private final IdempotentExecutor idem;
    private final ManualCheckAudit audit;
    private final JdbcClient jdbc;

    public record Claim(WithdrawalAttempts.Manual run) {}

    public Claim claim(String id, String checkId, String operator) {
        return new Claim(attempts.claimManual(id, checkId, operator));
    }

    public Object execute(ManualRecheck request, Claim claim) {
        var run = claim.run();
        var assessment = check.assess(run.rental(), run.billing());
        var result = assessment == null ? new Assessment(run.rental(), WithdrawalLocks.UNKNOWN) : assessment;
        for (int retry = 0; retry < 3; retry++) {
            var before = sessions.find(result.attempt().owner(), false).orElseThrow();
            if (!"WITHDRAWING".equals(before.status())) throw ACC_MANUAL_CHECK_CLOSED.failure();
            if (!"UNKNOWN".equals(result.verdict().result())
                    && before.sessionId() != null
                    && !termination.prepare(before)) continue;
            var response = request.save(idem, () -> apply(request, run, result, before));
            if (response.body() instanceof ManualRecheck.Result saved && "RESTORED".equals(saved.result()))
                restored.execute(result.attempt().owner());
            if (response.body() != null) return response.body();
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private IdempotentResponse apply(
            ManualRecheck request, WithdrawalAttempts.Manual run, Assessment result, SessionState before) {
        var a = result.attempt();
        var state = sessions.find(a.owner(), true).orElseThrow();
        if (!"WITHDRAWING".equals(state.status()) || !attempts.pending(a)) throw ACC_MANUAL_CHECK_CLOSED.failure();
        var now = time.now();
        var verdict = now.isBefore(a.deadline()) ? result.verdict() : WithdrawalLocks.UNKNOWN;
        boolean decided = !"UNKNOWN".equals(verdict.result());
        if (decided && state.recordNo() != before.recordNo()) return IdempotentResponse.temporary(200, null);
        if (!attempts.finish(a, verdict, now)) throw ACC_MANUAL_CHECK_IN_PROGRESS.failure();
        attempts.closeUnused(run, now);

        // 종결 트리거가 실행되기 전에 수동 회차를 남긴다. 재배정은 진행 중인 실행에 영향을 주지 않는다.
        int count = a.round() - 10;
        int rows = jdbc.sql("""
            UPDATE manual_check SET recheck_count=?,last_result='UNKNOWN',last_checked_at=?
            WHERE manual_check_id=? AND withdrawal_id=? AND status='OPEN'
            """)
                .params(count, Timestamp.from(now), request.id(), a.id())
                .update();
        if (rows != 1) throw ACC_MANUAL_CHECK_CLOSED.failure();
        String outcome = decided ? check.decide(state, a, verdict, now).status() : "UNKNOWN";
        return request.response(audit, a.owner(), null, a.id(), outcome, verdict.category(), count, now);
    }
}
