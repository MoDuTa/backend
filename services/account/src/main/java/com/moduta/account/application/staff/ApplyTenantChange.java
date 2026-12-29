package com.moduta.account.application.staff;

import java.sql.Timestamp;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-23 지자체 상태 변경 반영. 종료 사실을 먼저 커밋해 신규 발급과 재개를 막는다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantChange {
    private final JdbcClient jdbc;
    private final MasterPasswordNotice notices;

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
            UPDATE migration_agency g SET retention_until=migration_deadline(f.service_opened_at,3)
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
            notices.registered(id, c.applied());
            return;
        }
        jdbc.sql("""
            UPDATE tenant_followup SET applied_no=?,
              pending_work=CASE WHEN is_ready_confirmed THEN NULL ELSE '{"ready":true}'::jsonb END
            WHERE tenant_id=? AND applied_no<? AND ended_at IS NULL
            """).params(c.applied(), id, c.applied()).update();
    }
}
