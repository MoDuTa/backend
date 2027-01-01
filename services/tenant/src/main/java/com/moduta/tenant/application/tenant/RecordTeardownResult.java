package com.moduta.tenant.application.tenant;

import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-12 정리 확인. 승인과 별개로 현재 철거 작업의 첫 확정 결과만 기록한다. */
@Service
@RequiredArgsConstructor
public class RecordTeardownResult {
    private final JdbcClient jdbc;
    private final TenantTransitions transitions;

    @Transactional
    public void execute(String tenant, String job, String result, @Nullable String failure, Instant checkedAt) {
        if (transitions.find(tenant, true).isEmpty()) return;
        if (jdbc.sql("""
            UPDATE infrastructure_job j SET status=?,failure_reason=?,checked_at=?
            WHERE j.tenant_id=? AND j.job_id=? AND j.job_type='TEARDOWN' AND j.status='WAITING'
              AND EXISTS (SELECT FROM decommission_check_history d
                WHERE d.tenant_id=j.tenant_id AND d.job_id=j.job_id AND d.check_type='FINAL')
            """)
                        .param(result)
                        .param(failure)
                        .params(Timestamp.from(checkedAt), tenant, job)
                        .update()
                == 1)
            jdbc.sql(
                            "INSERT INTO operation_history(tenant_id,operation_type,actor_role,job_id) VALUES (?,'JOB_RESULT','SYSTEM',?)")
                    .params(tenant, job)
                    .update();
    }
}
