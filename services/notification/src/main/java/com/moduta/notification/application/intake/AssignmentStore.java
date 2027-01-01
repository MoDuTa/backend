package com.moduta.notification.application.intake;

import static com.moduta.notification.application.intake.Fields.require;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-03 알림 저장 및 전송. 배정 선후와 상태 사본은 팝업 생성보다 먼저 직렬화한다. */
@Repository
@RequiredArgsConstructor
class AssignmentStore {
    private final JdbcClient jdbc;

    void status(Fields p) {
        String account = p.id("accountId");
        long version = p.number("stateVersion");
        String status = p.one("status", "ACTIVE", "STOPPED");
        p.time("changedAt");
        jdbc.sql("SELECT merge_operator(?,?,?)")
                .params(account, version, status)
                .query()
                .singleRow();
        // 같은 버전의 모순은 ACTIVE가 먼저 왔어도 기존 팝업까지 취소한다.
        jdbc.sql("""
            WITH skipped AS (
                UPDATE delivery d SET status='SKIPPED', next_attempt_at=NULL
                FROM billing_operator o
                WHERE o.account_id=? AND o.is_conflicted AND d.recipient_id=o.account_id
                  AND d.channel='POPUP' AND d.status IN ('PENDING','TEMP_FAILED')
                RETURNING d.delivery_id,d.tenant_id
            )
            INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
            SELECT s.delivery_id,coalesce((SELECT max(attempt_no) FROM delivery_attempt WHERE delivery_id=s.delivery_id),0)+1,
                   s.tenant_id,statement_timestamp(),clock_timestamp(),'SKIPPED','VERSION_MISMATCH'
            FROM skipped s
            """).param(account).update();
    }

    boolean field(@Nullable String tenant, Fields p, Fields m, OffsetDateTime occurred) {
        int updated = jdbc.sql("""
            INSERT INTO field_assignment AS a(tenant_id,task_id,driver_id,assignment_no,action,assigned_at,processed_at)
            VALUES (?,?,?,?,?,?,clock_timestamp())
            ON CONFLICT (tenant_id,task_id,driver_id) DO UPDATE SET
              assignment_no=excluded.assignment_no,action=excluded.action,assigned_at=excluded.assigned_at,
              processed_at=excluded.processed_at WHERE a.assignment_no<excluded.assignment_no
            """)
                .param(tenant)
                .param(m.id("taskId"))
                .param(p.id("targetUserId"))
                .param(m.number("assignSeq"))
                .param(m.text("changeType"))
                .param(occurred)
                .update();
        if (updated == 0) return false;
        // 기한을 넘겨 도착한 새 순서라도 이전 순서의 미전달 푸시는 되살리지 않는다.
        jdbc.sql("""
            WITH skipped AS (
                UPDATE delivery d SET status='SKIPPED',next_attempt_at=NULL
                FROM send_request r
                WHERE d.request_id=r.request_id AND r.source_service='FIELD_OPS' AND r.target_type='APP'
                  AND r.tenant_id=:tenant AND d.tenant_id=:tenant AND r.business_ref=:task
                  AND r.target_id=:driver AND d.recipient_id=:driver AND d.channel='PUSH'
                  AND d.status IN ('PENDING','TEMP_FAILED') AND (r.payload->>'assignSeq')::bigint<:seq
                RETURNING d.delivery_id,d.tenant_id
            )
            INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
            SELECT s.delivery_id,coalesce((SELECT max(attempt_no) FROM delivery_attempt WHERE delivery_id=s.delivery_id),0)+1,
                   s.tenant_id,statement_timestamp(),clock_timestamp(),'SKIPPED','ASSIGNMENT_CHANGED'
            FROM skipped s
            """)
                .param("tenant", tenant)
                .param("task", m.id("taskId"))
                .param("driver", p.id("targetUserId"))
                .param("seq", m.number("assignSeq"))
                .update();
        return true;
    }

    private record PreviousAssignment(String operator, long sequence) {}

    // guard_assignment가 기존 알림 표시와 팝업 취소를 같은 거래로 처리한다.
    boolean change(@Nullable String tenant, Fields p, OffsetDateTime occurred) {
        String action = p.one("assignAction", "ASSIGNED", "REASSIGNED", "RELEASED");
        boolean released = action.equals("RELEASED");
        if (!action.equals("ASSIGNED")) p.id("previousAssigneeId");
        if (released) p.absent("assigneeId", "assigneeVersion");
        boolean pending = !released && (!p.has("assigneeId") || !p.has("assigneeVersion"));
        boolean assigned = !released && !pending;
        // 아직 사본이 없는 업무도 첫 배정과 보류 재배정이 이전 상태 조회·갱신 사이에 끼어들지 못하게 한다.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4006))")
                .param(p.id("businessId"))
                .query()
                .singleRow();
        // 중간 차수가 늦으면 발행자가 보낸 직전 담당자와 여기서 실제로 교체할 담당자가 다르다.
        var previous = pending && action.equals("REASSIGNED")
                ? jdbc.sql("""
                    SELECT operator_id,assignment_no FROM billing_assignment
                    WHERE task_id=? AND tenant_id IS NOT DISTINCT FROM ? AND operator_id IS NOT NULL FOR UPDATE
                    """)
                        .param(p.id("businessId"))
                        .param(tenant)
                        .query((rs, n) -> new PreviousAssignment(rs.getString(1), rs.getLong(2)))
                        .optional()
                : java.util.Optional.<PreviousAssignment>empty();
        int changed = jdbc.sql("""
            INSERT INTO billing_assignment AS b(task_id,tenant_id,assignment_no,operator_id,assigned_state_version,assigned_at,is_pending)
            VALUES (?,?,?,?,?,?,?)
            ON CONFLICT (task_id) DO UPDATE SET assignment_no=excluded.assignment_no,
              operator_id=excluded.operator_id, assigned_state_version=excluded.assigned_state_version,
              assigned_at=excluded.assigned_at,is_pending=excluded.is_pending
            WHERE b.tenant_id IS NOT DISTINCT FROM excluded.tenant_id AND
              (b.assignment_no<excluded.assignment_no OR
               (b.assignment_no=excluded.assignment_no AND b.is_pending AND excluded.operator_id IS NOT NULL))
            """)
                .param(p.id("businessId"))
                .param(tenant)
                .param(p.number("assignSeq"))
                .param(assigned ? p.id("assigneeId") : null)
                .param(assigned ? p.number("assigneeVersion") : null)
                .param(occurred)
                .param(pending)
                .update();
        if (changed == 0)
            require(
                    jdbc.sql(
                                    "SELECT EXISTS(SELECT FROM billing_assignment WHERE task_id=? AND tenant_id IS NOT DISTINCT FROM ?)")
                            .param(p.id("businessId"))
                            .param(tenant)
                            .query(Boolean.class)
                            .single(),
                    "assignment tenant");
        if (changed == 1 && previous.isPresent()) {
            // guard_assignment는 담당자가 비어 있으면 해제로 표시한다. 재배정 통지의 보류는 해제가 아니다.
            jdbc.sql("""
                UPDATE inbox_item i SET mark_reason='REASSIGNED' FROM send_request r
                WHERE i.request_id=r.request_id AND r.target_type='WEB_OPERATOR'
                  AND r.business_ref=:task AND r.tenant_id IS NOT DISTINCT FROM :tenant
                  AND r.target_id=:previous AND i.mark_reason='RELEASED'
                  AND r.assignment_no=:seq
                """)
                    .param("task", p.id("businessId"))
                    .param("tenant", tenant)
                    .param("previous", previous.get().operator())
                    .param("seq", previous.get().sequence())
                    .update();
        }
        return changed == 1 && assigned;
    }

    enum Eligibility {
        WAIT,
        SKIP,
        INBOX,
        BOTH;

        boolean inbox() {
            return this == INBOX || this == BOTH;
        }

        boolean popup() {
            return this == BOTH;
        }
    }

    Eligibility check(@Nullable String tenant, Fields p, boolean refund) {
        String operator = p.id("assigneeId");
        long version = p.number("assigneeVersion");
        if (refund) {
            p.absent("assignAction");
            var state = jdbc.sql("""
              SELECT CASE WHEN assignment_no>? THEN 'STALE'
                WHEN assignment_no<? OR is_pending THEN 'WAIT'
                WHEN operator_id=? AND assigned_state_version=? THEN 'CURRENT' ELSE 'STALE' END
              FROM billing_assignment WHERE task_id=? AND tenant_id IS NOT DISTINCT FROM ? FOR SHARE
              """)
                    .params(p.number("assignSeq"), p.number("assignSeq"), operator, version, p.id("businessId"))
                    .param(tenant)
                    .query(String.class)
                    .optional()
                    .orElse("WAIT");
            if (state.equals("WAIT")) return Eligibility.WAIT;
            if (!state.equals("CURRENT")) return Eligibility.SKIP;
        }
        Eligibility unknown = refund ? Eligibility.WAIT : Eligibility.INBOX;
        return jdbc.sql("""
            SELECT state_version, status, is_conflicted FROM billing_operator WHERE account_id=? FOR SHARE
            """)
                .param(operator)
                .query((rs, n) -> {
                    long current = rs.getLong(1);
                    boolean active = rs.getString(2).equals("ACTIVE") && !rs.getBoolean(3);
                    if (current < version) return unknown;
                    return current == version && active ? Eligibility.BOTH : Eligibility.SKIP;
                })
                .optional()
                .orElse(unknown);
    }
}
