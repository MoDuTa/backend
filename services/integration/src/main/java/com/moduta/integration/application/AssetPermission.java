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
    private final org.springframework.transaction.support.TransactionTemplate tx;

    public String region() {
        return deployment.tenantId().orElseThrow().value();
    }

    public long refresh() {
        return apply(fetch());
    }

    public JsonNode fetch() {
        var response = tenant.status(region());
        if (response == null) throw new org.springframework.web.client.ResourceAccessException("Tenant 응답 없음");
        return response.path("data");
    }

    public long apply(JsonNode data) {
        return tx.execute(ignored -> save(data));
    }

    private record Applied(long number, String status) {}

    public void reconcile(JsonNode data, JsonNode event) {
        tx.executeWithoutResult(ignored -> {
            save(data);
            if (!"APPLY".equals(event.path("changeType").asString(""))) return;
            long number = event.path("appliedNo").asLong(-1);
            String status = event.path("operationStatus").asString("");
            if (number < 1 || event.path("changeNo").asLong(-1) != number)
                throw new IllegalStateException("적용 확정 번호 불일치");
            var current = stored().orElseThrow();
            if (number > current.number() || (number == current.number() && !status.equals(current.status())))
                throw new IllegalStateException("적용 확정과 지자체 사본 불일치");
            if (number < current.number()) reserve(status, number);
        });
    }

    private java.util.Optional<Applied> stored() {
        return jdbc.sql("select applied_no,status from tenant_state where singleton_id=1 for update")
                .query((rs, row) -> new Applied(rs.getLong(1), rs.getString(2)))
                .optional();
    }

    private long save(JsonNode data) {
        if (!region().equals(data.path("tenantId").asString(""))) throw new IllegalStateException("관할 불일치");
        String status = data.path("operationStatus").asString("");
        var flags = data.path("flags");
        var reservation = data.path("reservation");
        long change = data.path("latestChangeNo").asLong(-1),
                applied = data.path("appliedNo").asLong(-1);
        if (applied < 1
                || change < applied
                || !flags.path("isAssetRegistrationAllowed").isBoolean()) throw new IllegalStateException("지자체 원본 불완전");
        var appliedAt = OffsetDateTime.parse(data.path("appliedAt").asString());
        String opened = data.path("firstActivatedAt").asString("ACTIVE".equals(status) ? appliedAt.toString() : "");
        var prior = stored();
        // 구버전 사본을 교체하기 전 종료 상태까지 포함해 빠진 작업만 복구한다.
        prior.ifPresent(previous -> reserve(previous.status(), previous.number()));
        long before = prior.map(Applied::number).orElse(0L);
        int saved = jdbc.sql("""
 insert into tenant_state(status,decision_flags,applied_no,applied_at,change_no,checked_at,service_opened_at,reservation_no,scheduled_status,scheduled_flags,scheduled_at)
 values(?,cast(? as jsonb),?,?,?,?,cast(nullif(?,'') as timestamptz),cast(nullif(?,'') as bigint),nullif(?,''),cast(nullif(?,'') as jsonb),cast(nullif(?,'') as timestamptz))
 on conflict(singleton_id) do update set status=excluded.status,decision_flags=excluded.decision_flags,applied_no=excluded.applied_no,
 applied_at=excluded.applied_at,change_no=excluded.change_no,checked_at=excluded.checked_at,
 service_opened_at=coalesce(tenant_state.service_opened_at,excluded.service_opened_at),
 reservation_no=excluded.reservation_no, scheduled_status=excluded.scheduled_status, scheduled_flags=excluded.scheduled_flags, scheduled_at=excluded.scheduled_at
 where tenant_state.status<>'ENDED' and tenant_state.change_no<=excluded.change_no and tenant_state.applied_no<=excluded.applied_no
 and (tenant_state.applied_no<excluded.applied_no or tenant_state.status=excluded.status)
 and (tenant_state.checked_at is null or tenant_state.checked_at<=excluded.checked_at)
 """)
                .params(
                        status,
                        flags.toString(),
                        applied,
                        appliedAt,
                        change,
                        OffsetDateTime.parse(data.path("checkedAt").asString()),
                        opened,
                        reservation.path("reservationNo").asString(""),
                        reservation.path("targetStatus").asString(""),
                        reservation.has("flags") ? reservation.path("flags").toString() : "",
                        reservation.path("effectiveAt").asString(""))
                .update();
        if (saved == 1) {
            if (applied > before) reserve(status, applied);
            return change;
        }
        // 최신 예정이 먼저 도착했어도 그보다 앞선 실제 적용 확정은 별도로 복구한다.
        // 조회한 변경 번호가 이미 오래됐으므로 이 응답으로 신규 접수를 허용하지 않는다.
        if (applied > before
                && jdbc.sql("""
            update tenant_state set status=?,decision_flags=cast(? as jsonb),applied_no=?,applied_at=?,
              service_opened_at=coalesce(service_opened_at,cast(nullif(?,'') as timestamptz))
            where singleton_id=1 and status<>'ENDED' and applied_no<? and change_no>?
            """)
                                .params(status, flags.toString(), applied, appliedAt, opened, applied, change)
                                .update()
                        == 1) {
            reserve(status, applied);
            return -1L;
        }
        return jdbc.sql(
                        "select change_no from tenant_state where singleton_id=1 and change_no=? and applied_no=? and status=? and status<>'ENDED'")
                .params(change, applied, status)
                .query(Long.class)
                .optional()
                .orElse(-1L);
    }

    private void reserve(String status, long applied) {
        var tasks = switch (status) {
            case "REGISTERED" -> java.util.List.<String>of();
            case "READY" -> java.util.List.of("CHECK_ASSETS", "PREPARE_POLICY", "PREPARE_MEMBERS");
            case "ACTIVE" -> java.util.List.of("FILL_MISSING", "RESUME_ACCOUNTS", "TRANSFER_RIGHTS");
            case "PAUSED" -> java.util.List.of("PAUSE_POLICY", "PAUSE_MEMBERS");
            case "ENDED" -> java.util.List.of("STOP_REGISTRATION", "CHECK_SENT_ASSETS", "PURGE_MEMBER_BODIES");
            default -> throw new IllegalStateException("지자체 원본 불완전");
        };
        for (var task : tasks) {
            jdbc.sql("""
                insert into tenant_followup(applied_no,task)
                select ?,? from tenant_state where singleton_id=1 and applied_no>=?
                and (migration_scope <> 'NONE' or ? not in ('PREPARE_POLICY','PREPARE_MEMBERS','RESUME_ACCOUNTS','TRANSFER_RIGHTS'))
                on conflict do nothing
                """).params(applied, task, applied, task).update();
        }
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
