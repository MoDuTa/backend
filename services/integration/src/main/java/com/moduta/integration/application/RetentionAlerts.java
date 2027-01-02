package com.moduta.integration.application;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-ITG-15 D-ITG-36 제안 기한. 전송 자체의 상한은 TransferRights에서도 검사한다. */
@Component
@RequiredArgsConstructor
public class RetentionAlerts {
    private final JdbcClient db;
    private final TenantRecoveryAlerts alerts;

    @Transactional
    public void check() {
        db.sql("""
 select o.origin_id, case when o.is_first_login_pending is false then 'ITG_RECOVERY_STOPPED' else 'ITG_RETRY_EXHAUSTED' end,
 extract(epoch from case when o.is_first_login_pending is false then member_deadline(o.origin_id,s.service_opened_at)
 else o.purge_check_started_at end)::text
 from member_origin o join tenant_state s on s.singleton_id=1
 where s.status<>'ENDED' and o.terminated_at is null
 and exists(select from migration_member m join migration b using(migration_id)
 where m.origin_id=o.origin_id and b.is_current and b.revoked_at is null and (o.is_first_login_pending is not false or b.phase='FINAL') and m.status not in ('ENDED','COMPLETED'))
 and now()>=member_deadline(o.origin_id,s.service_opened_at)
 and ((o.is_first_login_pending is not false and o.purge_login_verified is not true
 and now()>o.purge_check_started_at+interval '7 days')
 or (o.is_first_login_pending is false and now()>=member_deadline(o.origin_id,s.service_opened_at)+interval '30 days'))
 order by o.origin_id for update of o
 """)
                .query((r, n) -> new Cause(r.getString(1), r.getString(2), r.getString(3)))
                .list()
                .forEach(c -> alerts.exhausted(c.origin, "F-ITG-15-" + c.start, c.error));
    }

    private record Cause(String origin, String error, String start) {}
}
