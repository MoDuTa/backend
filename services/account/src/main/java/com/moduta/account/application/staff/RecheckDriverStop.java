package com.moduta.account.application.staff;

import com.moduta.account.application.staff.DriverStopCheck.Attempt;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-25 배송기사 계정 중지 결과 재확인. 실행 직전에 한 건만 선점한다. */
@Service
@RequiredArgsConstructor
public class RecheckDriverStop {
    private final TransactionTemplate tx;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final DriverStopCheck check;

    public void execute() {
        var attempt = tx.execute(transaction -> java.util.Optional.ofNullable(claim()));
        java.util.Objects.requireNonNull(attempt).ifPresent(check::execute);
    }

    private record Due(Attempt attempt, @Nullable Instant deadline) {}

    private @Nullable Attempt claim() {
        var cutoff = Timestamp.from(time.now());
        var due = jdbc.sql("""
            SELECT r.tenant_id,r.driver_id,r.stop_id,r.claim_id,r.check_count,r.claim_until
            FROM driver_stop_request r JOIN tenant_followup t ON t.tenant_id=r.tenant_id
            WHERE t.ended_at IS NULL AND r.status='PENDING' AND r.manual_at IS NULL
              AND r.next_check_at<=? AND (r.claim_until IS NULL OR r.claim_until<=?)
            ORDER BY r.next_check_at,r.stop_id LIMIT 1 FOR SHARE OF t SKIP LOCKED FOR UPDATE OF r SKIP LOCKED
            """)
                .params(cutoff, cutoff)
                .query((r, n) -> new Due(
                        new Attempt(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getInt(5)),
                        r.getTimestamp(6) == null ? null : r.getTimestamp(6).toInstant()))
                .optional();
        if (due.isEmpty()) return null;
        var a = due.get().attempt();
        var deadline = due.get().deadline();
        var now = time.now();
        if (deadline != null || a.count() == 10) {
            check.unknown(a, deadline == null ? now : deadline);
            return null;
        }
        var claim = numbers.next();
        jdbc.sql("""
            UPDATE driver_stop_request SET claim_id=?,claim_until=?,check_count=check_count+1
            WHERE tenant_id=? AND driver_id=? AND stop_id=? AND status='PENDING' AND manual_at IS NULL
            """)
                .params(claim, Timestamp.from(now.plus(DriverStopCheck.CLAIM_DURATION)), a.tenant(), a.driver(), a.id())
                .update();
        return new Attempt(a.tenant(), a.driver(), a.id(), claim, a.count() + 1);
    }
}
