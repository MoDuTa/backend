package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.manualcheck.ManualCheckAudit;
import com.moduta.account.application.manualcheck.ManualCheckReason;
import com.moduta.account.application.manualcheck.ManualRecheck;
import com.moduta.account.application.staff.DriverStopCheck.Attempt;
import com.moduta.account.application.withdrawal.ManualWithdrawalCheck;
import com.moduta.account.domain.SessionState;
import com.moduta.account.infra.client.DriverLockClient;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ACC-25 배송기사 계정 중지 결과 재확인 A1, F-ACC-26 시민 탈퇴 결과 재확인 A2. */
@Service
@RequiredArgsConstructor
public class RecheckManualCheck {
    private final ManualWithdrawalCheck withdrawal;
    private final StaffAccess access;
    private final JdbcClient jdbc;
    private final IdempotentExecutor idem;
    private final CommonErrorCodes errors;
    private final BusinessNumbers numbers;
    private final DatabaseTime time;
    private final Clock clock;
    private final DriverStopCheck check;
    private final DriverStopSessions sessions;
    private final DriverLockClient client;
    private final ManualCheckAudit audit;

    private record Assigned(
            String status, String kind, @Nullable String tenant, String origin) {}

    private record DriverClaim(Attempt attempt, boolean recovered) {}

    public Object execute(StaffActor actor, IdempotencyKey key, String manualCheckId, String reason) {
        String id = StaffContacts.requestId(manualCheckId);
        if (reason.codePointCount(0, reason.length()) > 200) throw ACC_INVALID_REQUEST.failure();
        ManualCheckReason.validate(reason);
        var request = new ManualRecheck(actor, id, key, reason);
        access.require(actor, "ACCOUNT_OPERATOR");
        try {
            // 멱등 키는 경로와 원문에 묶되 첫 트랜잭션에서는 응답을 고정하지 않는다.
            var start = request.save(idem, () -> IdempotentResponse.temporary(200, claim(actor, id)));
            if (start.isConfirmed()) {
                assigned(actor, id);
                return Objects.requireNonNull(start.body());
            }
            if (start.body() instanceof ManualWithdrawalCheck.Claim claim) return withdrawal.execute(request, claim);
            var a = (Attempt) Objects.requireNonNull(start.body());
            if (!check.ready(a, true)) throw ACC_MANUAL_CHECK_CLOSED.failure();
            var decision = DriverLockResult.call(client, a, clock);
            for (int retry = 0; retry < 3; retry++) {
                var before = sessions.driver(a.tenant(), a.driver(), false);
                if (!"STOPPING".equals(before.status())) throw ACC_MANUAL_CHECK_CLOSED.failure();
                if (decision.decided() && !sessions.prepare(before)) continue;
                var response = request.save(idem, () -> apply(request, a, decision, before));
                if (response.body() == null) continue;
                if (response.isConfirmed() && response.body() instanceof ManualRecheck.Result)
                    sessions.publish(before, time.now());
                return response.body();
            }
            throw ACC_SESSION_SYNC_FAILED.failure();
        } catch (BusinessException e) {
            if (e.getErrorCode().equals(errors.get(CommonError.KEY_CONFLICT))) throw ACC_REQUEST_CONFLICT.failure();
            throw e;
        }
    }

    private Assigned assigned(StaffActor actor, String id) {
        return jdbc.sql("""
            SELECT status,kind,tenant_id,coalesce(stop_id,withdrawal_id) FROM manual_check WHERE manual_check_id=? AND assignee_id=?
            """)
                .params(id, actor.id())
                .query((r, n) -> new Assigned(r.getString(1), r.getString(2), r.getString(3), r.getString(4)))
                .optional()
                .orElseThrow(ACC_MANUAL_CHECK_NOT_FOUND::failure);
    }

    private Object claim(StaffActor actor, String id) {
        var item = assigned(actor, id);
        if (!"OPEN".equals(item.status())) throw ACC_MANUAL_CHECK_CLOSED.failure();
        if ("WITHDRAWAL_CONFLICT".equals(item.kind())) throw ACC_MANUAL_CHECK_KIND_NOT_ALLOWED.failure();
        if ("WITHDRAWAL_UNRESOLVED".equals(item.kind())) return withdrawal.claim(item.origin(), id, actor.id());
        if (item.tenant() == null) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        String claimId = numbers.next();
        // 선점을 덮어쓰기 전에 같은 행을 잠가 최초 실행과 만료 회수를 구분한다.
        var claimed = jdbc.sql("""
            WITH due AS (
                SELECT tenant_id,stop_id,claim_id IS NOT NULL AS recovered FROM driver_stop_request
                WHERE tenant_id=? AND stop_id=? AND status='PENDING' AND manual_at IS NOT NULL
                  AND (claim_until IS NULL OR claim_until<=clock_timestamp()) FOR UPDATE
            )
            UPDATE driver_stop_request r SET claim_id=?, claim_until=clock_timestamp()+? * interval '1 second'
            FROM due WHERE r.tenant_id=due.tenant_id AND r.stop_id=due.stop_id
            RETURNING r.tenant_id,r.driver_id,r.stop_id,r.claim_id,r.check_count,due.recovered
            """)
                .params(item.tenant(), item.origin(), claimId, DriverStopCheck.CLAIM_DURATION.toSeconds())
                .query((r, n) -> new DriverClaim(
                        new Attempt(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getInt(5)),
                        r.getBoolean(6)))
                .optional();
        // 배정도 원 요청을 먼저 잠근다. 대기 중 담당자가 바뀌면 선점까지 되돌린다.
        if (!"OPEN".equals(assigned(actor, id).status())) throw ACC_MANUAL_CHECK_CLOSED.failure();
        var claim = claimed.orElseThrow(ACC_MANUAL_CHECK_IN_PROGRESS::failure);
        if (claim.recovered()) {
            int rows = jdbc.sql("""
                UPDATE manual_check SET recheck_count=recheck_count+1
                WHERE manual_check_id=? AND tenant_id=? AND stop_id=? AND status='OPEN'
                """).params(id, item.tenant(), item.origin()).update();
            if (rows != 1) throw ACC_MANUAL_CHECK_CLOSED.failure();
        }
        return claim.attempt();
    }

    private IdempotentResponse apply(ManualRecheck request, Attempt a, DriverLockResult decision, SessionState before) {
        var state = check.lockDriver(a);
        if (state == null) throw ACC_MANUAL_CHECK_CLOSED.failure();
        var pending = check.pending(a, true).orElseThrow(ACC_MANUAL_CHECK_IN_PROGRESS::failure);
        var now = time.now();
        boolean decided = decision.decided() && now.isBefore(pending.applyUntil());
        if (decided && state.recordNo() != before.recordNo()) return IdempotentResponse.temporary(200, null);

        // 원 요청의 종결 트리거가 건을 닫으면 변경할 수 없으므로 같은 트랜잭션에서 횟수를 먼저 올린다.
        int count = jdbc.sql("""
            UPDATE manual_check SET recheck_count=recheck_count+1, last_result='UNKNOWN', last_checked_at=?
            WHERE manual_check_id=? AND tenant_id=? AND stop_id=? AND status='OPEN' RETURNING recheck_count
            """)
                .params(Timestamp.from(now), request.id(), a.tenant(), a.id())
                .query(Integer.class)
                .optional()
                .orElseThrow(ACC_MANUAL_CHECK_CLOSED::failure);
        if (decided) {
            check.finish(a, decision, state, pending, now);
        } else {
            jdbc.sql("""
                UPDATE driver_stop_request SET claim_id=NULL,claim_until=NULL
                WHERE tenant_id=? AND stop_id=? AND claim_id=?
                """).params(a.tenant(), a.id()).param(a.claim()).update();
        }
        var outcome = !decided ? "UNKNOWN" : decision.kind() == DriverLockResult.Kind.LOCKED ? "CONFIRMED" : "RESTORED";
        return request.response(
                audit, a.driver(), a.tenant(), a.id(), outcome, decided ? decision.reason() : null, count, now);
    }
}
