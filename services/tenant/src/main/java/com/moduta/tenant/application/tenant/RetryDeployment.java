package com.moduta.tenant.application.tenant;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-17 지역 서비스 배포 결과 반영 E3. 장애 해소가 별도로 확인된 실패 건만 새 작업을 만든다. */
@Service
@RequiredArgsConstructor
public class RetryDeployment {
    private final TenantTransitions transitions;
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final Outbox outbox;

    @Transactional
    public void execute(String id, String resolvedJobId, Instant recoveredAt) {
        var area = transitions.find(id, true).orElse(null);
        if (area == null || !resolvedJobId.equals(area.job())) return;
        if (jdbc.sql("""
            UPDATE infrastructure_job SET recovery_notified_at=?
            WHERE tenant_id=? AND job_id=? AND job_type='DEPLOY' AND status IN ('WAITING','FAILED')
              AND recovery_notified_at IS NULL
            """).params(Timestamp.from(recoveredAt), id, resolvedJobId).update() == 1)
            retryIfRecovered(id, resolvedJobId);
    }

    // 양쪽 수신 경로 모두 지자체 행을 잠근 뒤 같은 트랜잭션에서 호출한다.
    void retryIfRecovered(String id, String resolvedJobId) {
        boolean eligible =
                jdbc.sql("""
            SELECT EXISTS (
            SELECT 1
            FROM infrastructure_job j JOIN tenant t ON t.tenant_id=j.tenant_id AND t.current_deployment_job_id=j.job_id
            WHERE j.tenant_id=? AND j.job_id=? AND j.job_type='DEPLOY' AND j.status='FAILED'
              AND t.operation_status='REGISTERED' AND t.deployment_status='FAILED'
              AND j.recovery_notified_at IS NOT NULL AND j.cancel_requested_at IS NULL
              AND NOT EXISTS (SELECT 1 FROM infrastructure_job x WHERE x.tenant_id=j.tenant_id AND x.job_type='TEARDOWN')
              AND NOT EXISTS (SELECT 1 FROM decommission_check_history h WHERE h.tenant_id=j.tenant_id)
              AND NOT EXISTS (SELECT 1 FROM status_reservation r WHERE r.tenant_id=j.tenant_id
                AND r.status='RESERVED' AND r.target_status='ENDED' AND r.effective_at<=clock_timestamp())
            )
            """).params(id, resolvedJobId).query(Boolean.class).single();
        if (!eligible) return;
        var job = numbers.next();
        jdbc.sql("""
            INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at)
            VALUES(?,?,'DEPLOY','WAITING',clock_timestamp())
            """).params(job, id).update();
        jdbc.sql(
                        "UPDATE tenant SET current_deployment_job_id=?,deployment_status='WAITING',version=version+1 WHERE tenant_id=?")
                .params(job, id)
                .update();
        jdbc.sql(
                        "INSERT INTO operation_history(tenant_id,operation_type,actor_role,job_id) VALUES (?,'JOB_REQUEST','SYSTEM',?)")
                .params(id, job)
                .update();
        outbox.add(OutboxEvent.of(
                        new EventType<>("EV-TNT-06", 1, TenantEvents.Deployment.class),
                        "deployment-requested",
                        id,
                        new TenantEvents.Deployment(id, job, "DEPLOY"))
                .withTenant(new TenantId(id)));
    }
}
