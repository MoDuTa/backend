package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-ITG-15 지역 스키마의 TENANT 예약만 선점한다. 시각 판단은 DB에 맡긴다. */
@Repository
@RequiredArgsConstructor
class TenantRecoveryQueue {
    private final JdbcClient db;
    private final BusinessNumbers ids;
    private final TenantRecoveryAlerts alerts;
    private static final int MAX_RETRIES = 10;

    record Claim(String id, long applied, String step, long generation, int attempts, int timeouts) {}

    static final class ExpiredClaim extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ExpiredClaim() {
            super("후속 작업 선점 만료");
        }
    }

    private record Pending(long applied, String step) {}

    void transfer() {
        var rows = db.sql("""
                select applied_no,task from tenant_followup f
                where completed_at is null and not exists (
                select 1 from recovery_task r where r.target_kind='TENANT'
                and r.target_ref=f.applied_no::text and r.step_code=f.task)
                order by applied_no,task limit 100 for update of f skip locked
                """)
                .query((rs, i) -> new Pending(rs.getLong(1), rs.getString(2)))
                .list();
        for (var row : rows) {
            db.sql("""
                insert into recovery_task(task_id,target_kind,target_ref,step_code,status,next_attempt_at)
                values(?,'TENANT',?,?,'WAITING',clock_timestamp())
                on conflict(target_kind,target_ref,step_code) do nothing
                """)
                    .params(ids.nextUuid().toString(), Long.toString(row.applied), row.step)
                    .update();
        }
    }

    int requeueImplemented() {
        return db.sql("""
with eligible as (
select r.task_id from recovery_task r
join tenant_followup f on r.target_ref=f.applied_no::text and r.step_code=f.task
join tenant_state t on t.singleton_id=1 and t.applied_no=f.applied_no
where r.target_kind='TENANT' and r.status='PAUSED' and r.reason_code='ITG_RECOVERY_STOPPED'
and f.completed_at is null and (
 (t.status='ENDED' and (f.task='CHECK_SENT_ASSETS' or
    (f.task='STOP_REGISTRATION' and t.decision_flags->>'isAssetRegistrationAllowed'='false')))
 or (((t.status='READY' and f.task='CHECK_ASSETS') or (t.status='ACTIVE' and f.task='FILL_MISSING'))
    and t.decision_flags->>'isAssetRegistrationAllowed'='true'
    and not coalesce(t.scheduled_status='ENDED' and t.scheduled_at<=clock_timestamp(),false))
)
and (select h.result_code from recovery_history h where h.task_id=r.task_id
order by h.occurred_at desc,h.history_id desc limit 1)='UNSUPPORTED'
order by r.task_id for update of r,f skip locked for share of t skip locked
)
update recovery_task r set status='WAITING',next_attempt_at=clock_timestamp(),reason_code=null
from eligible e where e.task_id=r.task_id
""").update();
    }

    Optional<Claim> claim() {
        return claim(false);
    }

    Optional<Claim> claim(boolean retriesOnly) {
        return db.sql("""
                with candidate as (
                select r.task_id from recovery_task r join tenant_followup f
                on r.target_ref=f.applied_no::text and r.step_code=f.task
                where r.target_kind='TENANT' and f.completed_at is null
                and (not ? or r.reason_code in ('ITG_STATE_UNAVAILABLE','ITG_RETRY_EXHAUSTED'))
                and ((r.status='WAITING' and r.next_attempt_at<=clock_timestamp())
                or (r.status='RUNNING' and r.lease_until<=clock_timestamp()))
                order by coalesce(r.next_attempt_at,r.lease_until),r.task_id
                limit 1 for update of r skip locked
                )
                update recovery_task r set status='RUNNING',claim_no=claim_no+1,
                lease_until=clock_timestamp()+interval '1 minute',next_attempt_at=null,reason_code=null
                from candidate c where c.task_id=r.task_id
                returning r.task_id,r.target_ref,r.step_code,r.claim_no,r.attempts,r.timeout_count
                """)
                .param(retriesOnly)
                .query((rs, i) -> new Claim(
                        rs.getString(1), rs.getLong(2), rs.getString(3), rs.getLong(4), rs.getInt(5), rs.getInt(6)))
                .optional();
    }

    boolean owns(Claim claim) {
        return db.sql("""
                select true from recovery_task r where task_id=? and status='RUNNING'
and exists(select from tenant_followup f where f.applied_no::text=r.target_ref and f.task=r.step_code and f.completed_at is null)
                and claim_no=? and lease_until>clock_timestamp() for update
                """)
                .params(claim.id, claim.generation)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    enum Outcome {
        DONE,
        SUPERSEDED,
        UNSUPPORTED,
        WAIT_CONDITION,
        RETRY,
        NO_RESPONSE
    }

    // 업무 변경, 선점 확인, 완료 기록과 이력은 반드시 같은 트랜잭션에서 저장한다.
    void finish(Claim claim, Outcome result) {
        String status = switch (result) {
            case DONE, SUPERSEDED -> "CLOSED";
            case UNSUPPORTED -> "PAUSED";
            case WAIT_CONDITION, RETRY, NO_RESPONSE -> "WAITING";
        };
        boolean failed = result == Outcome.RETRY || result == Outcome.NO_RESPONSE;
        int timeouts = result == Outcome.NO_RESPONSE ? claim.timeouts + 1 : 0;
        boolean exhausted = timeouts > MAX_RETRIES;
        int failures = result == Outcome.NO_RESPONSE ? timeouts : claim.attempts + 1;
        int seconds = failed
                ? switch (failures) {
                    case 1 -> 1;
                    case 2 -> 5;
                    case 3 -> 30;
                    default -> 300;
                }
                : 300;
        String reason = switch (result) {
            case UNSUPPORTED -> "ITG_RECOVERY_STOPPED";
            case RETRY, NO_RESPONSE -> exhausted ? "ITG_RETRY_EXHAUSTED" : "ITG_STATE_UNAVAILABLE";
            default -> "";
        };
        int saved = db.sql("""
                update recovery_task set status=?,lease_until=null,
                next_attempt_at=case when ?='WAITING' then clock_timestamp()+make_interval(secs => ?) end,
                attempts=attempts+?,timeout_count=?,reason_code=nullif(?,'')
                where task_id=? and status='RUNNING' and claim_no=? and lease_until>clock_timestamp()
                """)
                .params(status, status, seconds, failed ? 1 : 0, timeouts, reason, claim.id, claim.generation)
                .update();
        if (saved != 1) throw new ExpiredClaim();
        if (timeouts == MAX_RETRIES + 1) alerts.exhausted(claim);
        // 조건만 다시 확인한 경우에는 실제 재시도 이력을 쌓지 않는다.
        if (result == Outcome.WAIT_CONDITION) return;
        if (result == Outcome.DONE) {
            int completed = db.sql("""
                update tenant_followup set completed_at=clock_timestamp()
                where applied_no=? and task=? and completed_at is null
                """).params(claim.applied, claim.step).update();
            if (completed != 1) throw new IllegalStateException("후속 작업 예약 불일치");
        }
        db.sql("""
                insert into recovery_history(history_id,task_id,action_ref,occurred_at,result_code)
                values(?,?,?,clock_timestamp(),?)
                """)
                .params(
                        ids.nextUuid().toString(),
                        claim.id,
                        ids.nextUuid().toString(),
                        exhausted ? "RETRY_EXHAUSTED" : failed ? "RETRY" : result.name())
                .update();
    }
}
