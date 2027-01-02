package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.withdrawal.WithdrawalLocks.Verdict;
import com.moduta.account.domain.*;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.*;

/** F-ACC-26 시민 탈퇴 결과 재확인. 요청 행을 잠근 동안만 대상별 시도와 다음 확인 시각을 바꾼다. */
@Component
@RequiredArgsConstructor
class WithdrawalAttempts {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final WithdrawalEvents events;

    record Attempt(
            String id, String owner, Instant accepted, int round, String service, String attemptId, Instant deadline) {
        boolean manual() {
            return round > 10;
        }
    }

    private record Request(String owner, Instant accepted, Instant firstDeadline, int count, Instant next) {}

    List<String> due() {
        return jdbc.sql("""
            SELECT withdrawal_id FROM withdrawal_request WHERE status='PENDING' AND manual_at IS NULL
              AND next_check_at<=? ORDER BY next_check_at,withdrawal_id LIMIT 100
            """)
                .param(Timestamp.from(time.now()))
                .query(String.class)
                .list();
    }

    @Nullable
    Attempt claim(String id, @Nullable Instant firstDeadline) {
        boolean first = firstDeadline != null;
        var row = jdbc.sql("""
            SELECT account_id,accepted_at,first_deadline,check_count,next_check_at FROM withdrawal_request
            WHERE withdrawal_id=? AND status='PENDING' AND manual_at IS NULL AND next_check_at IS NOT NULL
            FOR UPDATE SKIP LOCKED
            """)
                .param(id)
                .query((r, n) -> new Request(
                        r.getString(1),
                        r.getTimestamp(2).toInstant(),
                        r.getTimestamp(3).toInstant(),
                        r.getInt(4),
                        r.getTimestamp(5).toInstant()))
                .optional();
        if (row.isEmpty()) return null;
        var request = row.get();
        var now = time.now();
        if (firstDeadline != null) {
            if (!now.isBefore(firstDeadline)
                    || request.count() != 0
                    || !request.next().equals(request.firstDeadline().plusSeconds(120))) return null;
        } else if (now.isBefore(request.next())) return null;
        if (!first) {
            // 호출 도중 중단된 회차는 기한을 넘겼을 때 한 번만 소진한다.
            var expired = jdbc.sql("""
                UPDATE withdrawal_attempt SET result='EXPIRED',finished_at=?
                WHERE withdrawal_id=? AND result='CLAIMED' AND deadline<=?
                RETURNING attempt_no,service,deadline
                """)
                    .params(Timestamp.from(now), id, Timestamp.from(now))
                    .query((r, n) -> new Attempt(
                            id,
                            request.owner(),
                            request.accepted(),
                            r.getInt(1),
                            r.getString(2),
                            "",
                            r.getTimestamp(3).toInstant()))
                    .optional();
            if (expired.isPresent()) {
                var lost = expired.get();
                lockResult(lost, "UNKNOWN");
                if (lost.round() > 0) {
                    defer(lost, lost.deadline(), now);
                    return null;
                }
            }
        }
        int round = first ? 0 : request.count() + 1;
        var deadline = firstDeadline == null ? now.plusSeconds(8) : firstDeadline;
        if (first) {
            // 접수 직후 중단에 대비한 복구 시각을 커밋 후 실제 첫 확인의 기한으로 맞춘다.
            var retryAt = Timestamp.from(deadline.plusSeconds(120));
            jdbc.sql(
                            "UPDATE withdrawal_request SET first_deadline=?,first_retry_at=?,next_check_at=? WHERE withdrawal_id=?")
                    .params(Timestamp.from(deadline), retryAt, retryAt, id)
                    .update();
        } else
            jdbc.sql("UPDATE withdrawal_request SET next_check_at=? WHERE withdrawal_id=?")
                    .params(Timestamp.from(deadline), id)
                    .update();
        return start(
                new Attempt(id, request.owner(), request.accepted(), round, "RENTAL", numbers.next(), deadline), now);
    }

    // API-ACC-74 실행 중 재배정은 허용된다. 두 대상 모두 처음 담당자로 선점하되 Billing은 승인 후에만 호출한다.
    record Manual(Attempt rental, Attempt billing) {}

    Manual claimManual(String id, String checkId, String operator) {
        var request = jdbc.sql("""
            SELECT account_id,accepted_at FROM withdrawal_request
            WHERE withdrawal_id=? AND status='PENDING' AND manual_at IS NOT NULL FOR UPDATE
            """)
                .param(id)
                .query((r, n) -> Map.entry(r.getString(1), r.getTimestamp(2).toInstant()))
                .optional()
                .orElseThrow(ACC_MANUAL_CHECK_CLOSED::failure);
        int count = jdbc.sql("""
            SELECT recheck_count FROM manual_check
            WHERE manual_check_id=? AND withdrawal_id=? AND status='OPEN' AND assignee_id=? FOR UPDATE
            """)
                .params(checkId, id, operator)
                .query(Integer.class)
                .optional()
                .orElseThrow(ACC_MANUAL_CHECK_NOT_FOUND::failure);

        var now = time.now();
        // 결과 저장 전에 중단된 실행은 다음 요청에서 회수한다. 호출하지 않은 대상은 잠금 판정을 바꾸지 않는다.
        var claimed = jdbc.sql("""
            SELECT attempt_no,service,deadline,called_at IS NOT NULL FROM withdrawal_attempt
            WHERE withdrawal_id=? AND result='CLAIMED'
            """)
                .param(id)
                .query((r, n) -> new Active(
                        r.getInt(1), r.getString(2), r.getTimestamp(3).toInstant(), r.getBoolean(4)))
                .list();
        int counted = count;
        for (var previous : claimed) {
            if (now.isBefore(previous.deadline())) throw ACC_MANUAL_CHECK_IN_PROGRESS.failure();
            // Rental과 Billing의 선점은 같은 회차다. 이전 버전에서 누적된 중단분도 회차로 복원한다.
            counted = Math.max(counted, previous.round() - 10);
            if (previous.called()) lockResult(id, previous.service(), "UNKNOWN");
        }
        if (!claimed.isEmpty()) {
            jdbc.sql("""
            UPDATE withdrawal_attempt SET result='EXPIRED',finished_at=?
            WHERE withdrawal_id=? AND result='CLAIMED' AND deadline<=?
            """).params(Timestamp.from(now), id, Timestamp.from(now)).update();
            int rows = jdbc.sql("""
                UPDATE manual_check SET recheck_count=?
                WHERE manual_check_id=? AND withdrawal_id=? AND status='OPEN'
                """).params(counted, checkId, id).update();
            if (rows != 1) throw ACC_MANUAL_CHECK_CLOSED.failure();
        }

        int round = 10 + counted + 1;
        var deadline = now.plusSeconds(8);
        var rental = new Attempt(id, request.getKey(), request.getValue(), round, "RENTAL", numbers.next(), deadline);
        var billing = new Attempt(id, request.getKey(), request.getValue(), round, "BILLING", numbers.next(), deadline);
        start(rental, now, operator, checkId, true);
        start(billing, now, operator, checkId, false);
        return new Manual(rental, billing);
    }

    private record Active(int round, String service, Instant deadline, boolean called) {}

    private Attempt start(Attempt a, Instant now) {
        return start(a, now, null, null, true);
    }

    private Attempt start(Attempt a, Instant now, @Nullable String operator, @Nullable String checkId, boolean called) {
        jdbc.sql("""
            INSERT INTO withdrawal_attempt(attempt_id,withdrawal_id,service,attempt_no,claimed_at,deadline,called_at,result,operator_id,assignment_ref)
            VALUES (?,?,?,?,?,?,?,'CLAIMED',?,?)
            """)
                .params(
                        a.attemptId(),
                        a.id(),
                        a.service(),
                        a.round(),
                        Timestamp.from(now),
                        Timestamp.from(a.deadline()))
                .param(called ? Timestamp.from(now) : null)
                .param(operator)
                .param(checkId)
                .update();
        return a;
    }

    boolean pending(Attempt a) {
        return jdbc.sql("""
            SELECT withdrawal_id FROM withdrawal_request WHERE withdrawal_id=? AND status='PENDING'
              AND (manual_at IS NOT NULL)=? AND check_count=? FOR UPDATE
            """)
                .params(a.id(), a.manual(), a.manual() ? 10 : Math.max(0, a.round() - 1))
                .query(String.class)
                .optional()
                .isPresent();
    }

    boolean finish(Attempt a, Verdict v, Instant now) {
        if (!now.isBefore(a.deadline()) && !(a.manual() && "UNKNOWN".equals(v.result()))) return false;
        int rows = jdbc.sql("""
            UPDATE withdrawal_attempt SET result=?,finished_at=? WHERE withdrawal_id=? AND attempt_id=?
              AND result='CLAIMED' AND deadline=? AND called_at IS NOT NULL
            """)
                .params(v.result(), Timestamp.from(now), a.id(), a.attemptId(), Timestamp.from(a.deadline()))
                .update();
        if (rows != 1) return false;
        lockResult(a, v.result());
        return true;
    }

    private void lockResult(Attempt a, String result) {
        lockResult(a.id(), a.service(), result);
    }

    private void lockResult(String id, String service, String result) {
        jdbc.sql(
                        "RENTAL".equals(service)
                                ? "UPDATE withdrawal_request SET rental_lock=? WHERE withdrawal_id=?"
                                : "UPDATE withdrawal_request SET billing_lock=? WHERE withdrawal_id=?")
                .params(result, id)
                .update();
    }

    Attempt billing(Attempt a, Instant now) {
        return start(
                new Attempt(a.id(), a.owner(), a.accepted(), a.round(), "BILLING", numbers.next(), a.deadline()), now);
    }

    void markBillingCalled(Attempt billing, Instant now) {
        int rows = jdbc.sql("""
            UPDATE withdrawal_attempt SET called_at=?
            WHERE withdrawal_id=? AND attempt_id=? AND result='CLAIMED' AND called_at IS NULL AND deadline>?
            """)
                .params(Timestamp.from(now), billing.id(), billing.attemptId(), Timestamp.from(now))
                .update();
        if (rows != 1) throw ACC_MANUAL_CHECK_IN_PROGRESS.failure();
    }

    void closeUnused(Manual run, Instant now) {
        jdbc.sql("""
            UPDATE withdrawal_attempt SET result='EXPIRED',finished_at=?
            WHERE withdrawal_id=? AND attempt_no=? AND result='CLAIMED' AND called_at IS NULL
            """)
                .params(Timestamp.from(now), run.rental().id(), run.rental().round())
                .update();
    }

    void defer(Attempt a, Instant end, Instant now) {
        if (a.round() == 0) return;
        if (a.round() == 10) {
            events.handoff(a.id(), now);
            return;
        }
        var next = end.plusSeconds(a.round() == 1 ? 300 : 900);
        jdbc.sql("UPDATE withdrawal_request SET check_count=?,next_check_at=? WHERE withdrawal_id=?")
                .params(a.round(), Timestamp.from(next), a.id())
                .update();
    }

    ApplyWithdrawal.Result decide(Attempt a, Verdict v, Instant now) {
        boolean approved = "APPROVED".equals(v.result());
        String status = approved ? "CONFIRMED" : "RESTORED";
        jdbc.sql("""
            UPDATE withdrawal_request SET status=?,reject_reason=?,confirmed_at=?,next_check_at=NULL,check_count=?
            WHERE withdrawal_id=? AND status='PENDING'
            """)
                .param(status)
                .param(v.category())
                .param(approved ? Timestamp.from(now) : null)
                .params(Math.min(a.round(), 10), a.id())
                .update();
        return new ApplyWithdrawal.Result(a.id(), status, v.category(), a.accepted());
    }
}
