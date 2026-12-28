package com.moduta.integration.application;

import com.moduta.common.core.deployment.DeploymentNames;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** F-ITG-01·05 원본 대조와 접수 직전 허용 여부 확인 */
@Service
@RequiredArgsConstructor
public class AssetPermission {
    private final com.moduta.integration.infra.TenantClient tenant;
    private final DeploymentNames deployment;
    private final JdbcClient jdbc;

    public String region() {
        return deployment.tenantId().orElseThrow().value();
    }

    public long refresh() {
        return apply(fetch());
    }

    public JsonNode fetch() {
        return tenant.status(region()).path("data");
    }

    public long apply(JsonNode data) {
        if (!region().equals(data.path("tenantId").asString(""))) throw new IllegalStateException("관할 불일치");
        String status = data.path("operationStatus").asString("");
        var flags = data.path("flags");
        var reservation = data.path("reservation");
        long change = data.path("latestChangeNo").asLong(-1),
                applied = data.path("appliedNo").asLong(-1);
        if (applied < 1
                || change < applied
                || !flags.path("isAssetRegistrationAllowed").isBoolean()) throw new IllegalStateException("지자체 원본 불완전");
        int saved = jdbc.sql("""
 insert into tenant_state(status,decision_flags,applied_no,applied_at,change_no,checked_at,service_opened_at,reservation_no,scheduled_status,scheduled_flags,scheduled_at)
 values(?,cast(? as jsonb),?,?,?,?,cast(nullif(?,'') as timestamptz),cast(nullif(?,'') as bigint),nullif(?,''),cast(nullif(?,'') as jsonb),cast(nullif(?,'') as timestamptz))
 on conflict(singleton_id) do update set status=excluded.status,decision_flags=excluded.decision_flags,applied_no=excluded.applied_no,
 applied_at=excluded.applied_at,change_no=excluded.change_no,checked_at=excluded.checked_at,
 service_opened_at=coalesce(tenant_state.service_opened_at,excluded.service_opened_at),
 reservation_no=excluded.reservation_no, scheduled_status=excluded.scheduled_status, scheduled_flags=excluded.scheduled_flags, scheduled_at=excluded.scheduled_at
 where tenant_state.status<>'ENDED' and tenant_state.change_no<=excluded.change_no and tenant_state.applied_no<=excluded.applied_no
 and (tenant_state.checked_at is null or tenant_state.checked_at<=excluded.checked_at)
 """)
                .params(
                        status,
                        flags.toString(),
                        applied,
                        OffsetDateTime.parse(data.path("appliedAt").asString()),
                        change,
                        OffsetDateTime.parse(data.path("checkedAt").asString()),
                        data.path("firstActivatedAt").asString(""),
                        reservation.path("reservationNo").asString(""),
                        reservation.path("targetStatus").asString(""),
                        reservation.has("flags") ? reservation.path("flags").toString() : "",
                        reservation.path("effectiveAt").asString(""))
                .update();
        if (saved == 1) return change;
        return jdbc.sql(
                        "select change_no from tenant_state where singleton_id=1 and change_no=? and applied_no=? and status<>'ENDED'")
                .params(change, applied)
                .query(Long.class)
                .optional()
                .orElse(-1L);
    }

    public void lock(long change) {
        boolean allowed =
                jdbc.sql("""
 select change_no=? and status in ('READY','ACTIVE','PAUSED') and decision_flags->>'isAssetRegistrationAllowed'='true'
 and not coalesce(scheduled_status='ENDED' and scheduled_at<=clock_timestamp(),false)
 from tenant_state where singleton_id=1 for update
 """).param(change).query(Boolean.class).optional().orElse(false);
        if (!allowed) throw new IllegalStateException("현재 지자체 자산 접수 불가");
    }
}
