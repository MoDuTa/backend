package com.moduta.policy.application.operating;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.policy.domain.MonthlyOperatingHours;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-11 신규 지자체 기본 정책 생성. 같은 이름으로 다시 등록해도 새 지자체 번호의 이력만 본다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class CreateInitialPolicy {
    private final JdbcClient jdbc;
    private final OperatingLedger ledger;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final JsonMapper json;

    @Transactional
    public void execute(String tenantId, String tenantName) {
        jdbc.sql("SELECT pg_advisory_xact_lock(24017, ?)")
                .param(Integer.parseInt(tenantId))
                .query()
                .singleRow();
        // EV-TNT-01의 세 번호는 모두 1이다. 먼저 온 이름 변경과 상태 변경을 각각 유지한다.
        jdbc.sql("""
                INSERT INTO tenant_snapshot AS s (tenant_id, tenant_name, info_change_no, applied_no, latest_no)
                VALUES (:tenant, :name, 1, 1, 1)
                ON CONFLICT (tenant_id) DO UPDATE SET
                    tenant_name = CASE WHEN coalesce(s.info_change_no, 0) < 1 THEN excluded.tenant_name ELSE s.tenant_name END,
                    info_change_no = greatest(s.info_change_no, 1),
                    applied_no = greatest(s.applied_no, 1),
                    latest_no = greatest(s.latest_no, 1)
                WHERE s.ended_at IS NULL AND NOT s.is_end_pending AND (coalesce(s.info_change_no, 0) < 1
                    OR coalesce(s.applied_no, 0) < 1 OR coalesce(s.latest_no, 0) < 1)
                """).param("tenant", tenantId).param("name", tenantName).update();
        boolean eligible = jdbc.sql("""
                SELECT ended_at IS NULL AND NOT is_end_pending AND (latest_no=1 OR is_import_open)
                FROM tenant_snapshot WHERE tenant_id=? FOR UPDATE
                """).param(tenantId).query(Boolean.class).single();
        if (eligible && !hasHistory(tenantId)) create(tenantId);
    }

    // F-POL-16이 동일 지자체의 잠금과 사본 행을 잡고 상태를 반영한 뒤 호출한다.
    void recover(ApplyTenantStatus.Change source) {
        String id = source.id();
        boolean current = jdbc.sql("""
                SELECT applied_no=? AND ended_at IS NULL AND NOT is_end_pending AND is_import_open=?
                FROM tenant_snapshot WHERE tenant_id=?
                """)
                .params(source.applied(), source.status() == TenantStatus.READY, id)
                .query(Boolean.class)
                .single();
        if (!current || hasHistory(id)) return;
        if (source.status() == TenantStatus.REGISTERED || source.status() == TenantStatus.READY) {
            create(id);
        } else if (source.status() == TenantStatus.ACTIVE || source.status() == TenantStatus.PAUSED) {
            log.warn("F-POL-16 운영 정책 이력 누락으로 운영 확인 필요 tenantId={} status={}", id, source.status());
        }
    }

    private boolean hasHistory(String tenantId) {
        return jdbc.sql("SELECT EXISTS (SELECT FROM document_version WHERE tenant_id=?)")
                .param(tenantId)
                .query(Boolean.class)
                .single();
    }

    private void create(String tenantId) {
        var now = OffsetDateTime.ofInstant(databaseTime.now(), OperatingChange.KST);
        var rule = json.createObjectNode();
        rule.putNull("chargeUnitMinutes");
        rule.putNull("unitFee");
        rule.putNull("graceMinutes");
        rule.putNull("feeCap");
        rule.put("theftHours", 4);
        rule.put("lossHours", 24);
        rule.putNull("refundDays");
        rule.putNull("refundType");
        rule.putArray(MonthlyOperatingHours.FIELD);
        var version = new LocalVersion(
                numbers.next(),
                null,
                now,
                "INITIAL",
                "매월 24시간 운영합니다. 도난 기준은 반납 예정 시각 이후 4시간, 분실 기준은 24시간입니다.",
                "지자체 기본 운영 정책",
                List.of(),
                List.of(),
                List.of(),
                json.createObjectNode(),
                rule,
                json.createArrayNode());
        ledger.initial(tenantId, version, now);
    }
}
