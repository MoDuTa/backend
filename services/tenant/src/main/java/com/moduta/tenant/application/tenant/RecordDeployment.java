package com.moduta.tenant.application.tenant;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-17 지역 서비스 배포 결과 반영 */
@Service
@RequiredArgsConstructor
public class RecordDeployment {
    private final TenantTransitions transitions;
    private final JdbcClient jdbc;
    private final PrepareTenant prepare;
    private final RetryDeployment retry;

    record Pending(UUID event, Instant changed) {}

    @Transactional
    public void execute(String id, String job, String result, @Nullable String failure, Instant checked) {
        var area = transitions.find(id, true).orElse(null);
        if (area == null || !job.equals(area.job()) || !"WAITING".equals(area.deployment())) return;
        if (jdbc.sql("""
            UPDATE infrastructure_job SET status=?,failure_reason=?,checked_at=?
            WHERE tenant_id=? AND job_id=? AND job_type='DEPLOY' AND status='WAITING'
            """)
                        .param(result)
                        .param(failure)
                        .params(Timestamp.from(checked), id, job)
                        .update()
                != 1) return;
        jdbc.sql(
                        "INSERT INTO operation_history(tenant_id,operation_type,actor_role,job_id) VALUES (?,'JOB_RESULT','SYSTEM',?)")
                .params(id, job)
                .update();
        if (area.status().equals("ENDED")) {
            jdbc.sql("DELETE FROM pending_preparation WHERE tenant_id=?")
                    .param(id)
                    .update();
            return;
        }
        jdbc.sql(
                        "UPDATE tenant SET deployment_status=?,version=version+1 WHERE tenant_id=? AND current_deployment_job_id=?")
                .params(result, id, job)
                .update();
        if ("FAILED".equals(result)) {
            retry.retryIfRecovered(id, job);
            return;
        }
        if (!"COMPLETED".equals(result) || !"REGISTERED".equals(area.status())) return;
        var pending = jdbc.sql("SELECT event_id,changed_at FROM pending_preparation WHERE tenant_id=?")
                .param(id)
                .query((r, n) -> new Pending(
                        r.getObject(1, UUID.class), r.getTimestamp(2).toInstant()))
                .optional();
        if (pending.isPresent()) prepare.execute(id, pending.get().event, pending.get().changed);
        else if ("NOT_ISSUED".equals(area.issuance()))
            transitions.notify(area, "TNT_MASTER_ISSUABLE", null, null, null);
    }
}
