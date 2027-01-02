package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.application.tenant.StatusReservations.KST;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.tenant.TenantTransitions.StatusChange;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-TNT-19 운영 중지·종료 예정 적용. 재시작 때도 같은 조회로 미처리 예약을 찾는다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ApplyStatusReservations {
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final DatabaseTime time;
    private final TenantTransitions transitions;
    private final StatusReservations reservations;
    private final RequestDeploymentCancellation cancellation;

    private record Due(String id, long number, Instant effective) {}

    public void execute() {
        var due = jdbc.sql("""
            SELECT tenant_id,reservation_no,effective_at FROM status_reservation
            WHERE status='RESERVED' AND effective_at<=? ORDER BY effective_at,tenant_id
            """)
                .param(Timestamp.from(time.now()))
                .query((r, n) ->
                        new Due(r.getString(1), r.getLong(2), r.getTimestamp(3).toInstant()))
                .list();
        for (var candidate : due) {
            try {
                transaction.executeWithoutResult(s -> apply(candidate));
            } catch (RuntimeException failure) {
                log.error("지자체 {} 예약 {} 적용 실패, 다음 회차에 재확인", candidate.id, candidate.number, failure);
            }
        }
    }

    private void apply(Due due) {
        var area = transitions.area(due.id, true);
        var current = reservations.current(due.id);
        if (current == null
                || current.number() != due.number
                || !current.effective().equals(due.effective)
                || area.status().equals("ENDED")
                || area.latest() < due.number) return;
        String target = current.target();
        boolean end = target.equals("ENDED");
        if (!end && !area.status().equals("ACTIVE")) return;
        var state = reservations.state(area);
        boolean cancel = end && !state.prepared();
        String termination = end ? (cancel ? "CANCEL_REGISTRATION" : "NORMAL") : null;
        Instant now = time.now();
        if (now.isBefore(due.effective)) return;
        var at = Timestamp.from(now);
        long change = area.latest() + 1;
        if (jdbc.sql("""
            UPDATE status_reservation SET status='APPLIED',closed_change_no=?
            WHERE tenant_id=? AND reservation_no=? AND effective_at=? AND status='RESERVED'
            """)
                        .params(change, due.id, due.number, Timestamp.from(due.effective))
                        .update()
                != 1) return;
        long history = jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,reservation_no,change_no,reason,before_value,after_value)
            VALUES(?,'APPLY','SYSTEM',?,?,?,jsonb_build_object('operationStatus',?::text),jsonb_build_object('statusActorRole',?::text,'operationStatus',?::text))
            RETURNING history_id
            """)
                .params(due.id, due.number, change, current.reason(), area.status(), current.role(), target)
                .query(Long.class)
                .single();
        jdbc.sql("""
            INSERT INTO status_history(tenant_id,history_id,applied_no,previous_applied_no,operation_status,applied_at)
            VALUES(?,?,?,?,?,?)
            """)
                .params(due.id, history, change, area.applied(), target, at)
                .update();
        jdbc.sql("""
            UPDATE tenant SET operation_status=?,status_reason=?,status_actor_role=?,termination_type=?,
              ended_at=?,cleanup_completed_at=?,latest_status_change_no=?,applied_status_change_no=?,version=version+1
            WHERE tenant_id=?
            """)
                .params(target, current.reason(), current.role())
                .param(termination)
                .param(end ? at : null)
                .param(cancel ? at : null)
                .params(change, change, due.id)
                .update();
        if (end) invalidate(due.id, at);
        if (cancel) {
            jdbc.sql("""
                INSERT INTO operation_history(tenant_id,operation_type,actor_role) VALUES(?,'CLEANUP','SYSTEM')
                """).param(due.id).update();
            cancellation.requestIfWaiting(due.id, now);
        }
        var appliedAt = now.atOffset(KST);
        transitions.publish(
                new StatusChange(
                        due.id,
                        "APPLY",
                        change,
                        change,
                        area.applied(),
                        target,
                        GetTenantStatus.appliedFlags(target, state.activated() && !cancel),
                        appliedAt,
                        termination,
                        end ? appliedAt : null,
                        null,
                        due.number),
                now);
    }

    private void invalidate(String id, Timestamp at) {
        jdbc.sql("""
            WITH invalid AS (
                UPDATE activation_request SET status='INVALID',handled_at=?
                WHERE tenant_id=? AND status='PENDING' RETURNING tenant_id,request_id)
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,request_id)
            SELECT tenant_id,'INVALIDATE','SYSTEM',request_id FROM invalid
            """).params(at, id).update();
    }
}
