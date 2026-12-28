package com.moduta.account.application.staff;

import com.moduta.common.event.outbox.Outbox;
import java.sql.Timestamp;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-23 지자체 상태 변경 반영. 종료 사실을 먼저 커밋해 신규 발급과 재개를 막는다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantChange {
    private final JdbcClient jdbc;
    private final Outbox outbox;

    @Transactional
    public void execute(TenantChange c) {
        String id = c.tenant();
        jdbc.sql("""
            INSERT INTO tenant_followup(tenant_id,latest_no,applied_no,is_ready_confirmed)
            VALUES (?,?,0,false) ON CONFLICT(tenant_id) DO UPDATE
            SET latest_no=greatest(tenant_followup.latest_no,excluded.latest_no)
            """).params(id, c.latest()).update();
        if (!c.apply()) return;
        if (c.first() != null) {
            jdbc.sql("UPDATE tenant_followup SET service_opened_at=? WHERE tenant_id=? AND service_opened_at IS NULL")
                    .params(Timestamp.from(c.first()), id)
                    .update();
            jdbc.sql("""
            UPDATE migration_agency g SET retention_until=f.service_opened_at+interval '3 years'
            FROM tenant_followup f WHERE g.tenant_id=? AND f.tenant_id=g.tenant_id AND g.retention_until IS NULL
            """).param(id).update();
        }
        if (c.ended() != null) {
            int changed = jdbc.sql("""
                UPDATE tenant_followup SET applied_no=?,ended_at=?,pending_work='{"closing":true}'::jsonb
                WHERE tenant_id=? AND applied_no<? AND ended_at IS NULL
                """)
                    .params(c.applied(), Timestamp.from(c.ended()), id, c.applied())
                    .update();
            // Redis 원본 확인 표시 자체가 실패해도 F-ACC-20이 종료 확정 원본에서 차단 사본을 만든다.
            // 계정별 종료가 성공하면 더 높은 기록 순번의 END가 이 작업보다 우선한다.
            if (changed == 1) jdbc.sql("""
                INSERT INTO session_sync(account_id,record_no,session_id,session_version,operation,next_attempt_at)
                SELECT account_id,record_no,session_id,session_version,'RESTRICT',clock_timestamp()
                FROM login_session WHERE tenant_id=?
                ON CONFLICT (account_id,record_no) DO UPDATE SET
                  next_attempt_at=clock_timestamp(),applied_at=NULL,recheck_at=NULL,verified_at=NULL
                """).param(id).update();
            return;
        }
        if ("REGISTERED".equals(c.state())) {
            jdbc.sql("""
            UPDATE tenant_followup SET applied_no=? WHERE tenant_id=? AND applied_no<? AND NOT is_ready_confirmed AND ended_at IS NULL
            """).params(c.applied(), id, c.applied()).update();
            // 보낸 행이 이미 정리됐으면 최초 변경 때 함께 보관한 원본으로만 복구한다.
            jdbc.sql("""
                INSERT INTO outbox_event(event_id,event_type,schema_version,topic,message_key,tenant_id,
                    payload,occurred_at,status,attempt_count,next_attempt_at)
                SELECT (pending_work->>'eventId')::uuid,'EV-ACC-07',1,pending_work->>'topic',tenant_id,tenant_id,
                    pending_work->'payload',(pending_work->>'changedAt')::timestamptz,'PENDING',0,clock_timestamp()
                FROM tenant_followup WHERE tenant_id=? AND NOT is_ready_confirmed AND ended_at IS NULL AND applied_no=?
                  AND pending_work->>'eventId' IS NOT NULL AND pending_work->>'topic' IS NOT NULL
                  AND pending_work->'payload'->>'tenantId'=tenant_id
                  AND pending_work->'payload'->>'accountId'=pending_work->>'masterAccountId'
                ON CONFLICT(event_id) DO NOTHING
                """).params(id, c.applied()).update();
            // 이전 판의 대기 기록에는 최초 변경 시각과 MASTER만 있다. 일치하는 원본 한 건만 다시 연다.
            jdbc.sql("""
            SELECT o.event_id FROM tenant_followup f JOIN outbox_event o ON o.tenant_id=f.tenant_id
            WHERE f.tenant_id=? AND NOT f.is_ready_confirmed AND f.ended_at IS NULL AND f.applied_no=?
              AND o.event_type='EV-ACC-07' AND o.message_key=f.tenant_id
              AND o.payload->>'accountId'=f.pending_work->>'masterAccountId'
              AND o.payload->>'tenantId'=f.tenant_id
              AND CASE WHEN f.pending_work->>'eventId' IS NOT NULL
                  THEN o.event_id=(f.pending_work->>'eventId')::uuid
                  ELSE o.occurred_at=(f.pending_work->>'changedAt')::timestamptz END
            """).params(id, c.applied()).query(UUID.class).optional().ifPresent(outbox::resend);
            return;
        }
        jdbc.sql("""
            UPDATE tenant_followup SET applied_no=?,
              pending_work=CASE WHEN is_ready_confirmed THEN NULL ELSE '{"ready":true}'::jsonb END
            WHERE tenant_id=? AND applied_no<? AND ended_at IS NULL
            """).params(c.applied(), id, c.applied()).update();
    }
}
