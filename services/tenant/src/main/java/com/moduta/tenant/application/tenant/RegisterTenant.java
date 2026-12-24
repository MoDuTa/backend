package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.number.BusinessNumbers;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-01 지자체 등록 */
@Service
@RequiredArgsConstructor
public class RegisterTenant {
    private final TenantRegistration registry;
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final TenantEvents events;
    private final ApplicationEventPublisher changes;
    private final Clock clock;

    public record Result(
            String tenantId,
            String operationStatus,
            String deploymentStatus,
            String deploymentJobId,
            boolean isDeploymentRequested,
            String masterIssuanceStatus,
            long version,
            long appliedNo,
            long latestChangeNo,
            long infoChangeNo) {}

    @Transactional
    public Result execute(TenantRegistration.Form c, String actor) {
        c.validate(false);
        var issued = registry.lock();
        registry.verify(
                new TenantRegistration.Search(c.tenantName(), c.officialCode(), null), c.confirmedPastTenantIds());
        if (issued >= 999) throw TNT_NUMBER_EXHAUSTED.failure();
        var id = jdbc.sql("SELECT allocate_tenant_id()").query(String.class).single();
        var job = numbers.next();
        var b = c.mapBounds();
        var now = clock.instant();
        var when = java.sql.Timestamp.from(now);
        jdbc.sql(
                        "INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,operation_status,deployment_status,master_issuance_status,created_at) VALUES (?,?,?,?,?,?,?,'REGISTERED','WAITING','NOT_ISSUED',?)")
                .params(
                        id,
                        c.tenantName(),
                        c.officialCode(),
                        b.southLatitude(),
                        b.westLongitude(),
                        b.northLatitude(),
                        b.eastLongitude(),
                        when)
                .update();
        jdbc.sql(
                        "INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at) VALUES (?,?,'DEPLOY','WAITING',?)")
                .params(job, id, when)
                .update();
        jdbc.sql("UPDATE tenant SET current_deployment_job_id=? WHERE tenant_id=?")
                .params(job, id)
                .update();
        var history = jdbc.sql(
                        "INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,change_no,info_change_no,document_no,received_on) VALUES (?,'REGISTER','CENTRAL_MASTER',?,1,1,?,?) RETURNING history_id")
                .params(id, actor, c.documentNo(), c.receivedOn())
                .query(Long.class)
                .single();
        jdbc.sql(
                        "INSERT INTO status_history(history_id,tenant_id,applied_no,operation_status,applied_at) VALUES (?,?,1,'REGISTERED',?)")
                .params(history, id, when)
                .update();
        jdbc.sql(
                        "INSERT INTO operation_history(tenant_id,operation_type,actor_role,job_id) VALUES (?,'JOB_REQUEST','SYSTEM',?)")
                .params(id, job)
                .update();
        events.register(id, c.tenantName(), job, now);
        changes.publishEvent(new RefreshTenantStatus.Changed(id));
        // API-TNT-13 E2: 아웃박스에 저장한 시점에는 인프라 전달 여부를 확인할 수 없다.
        return new Result(id, "REGISTERED", "WAITING", job, false, "NOT_ISSUED", 1, 1, 1, 1);
    }
}
