package com.moduta.fieldops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** D-FOP-05·34·37 기존 행이 있는 직전 판에서 절감 효과 제거·감사 대상 확장·주석 정리 마이그레이션을 검증한다. */
@IntegrationTest
@SpringBootTest
class FieldOpsSchemaCleanupUpgradeTest {
    private static final String PREVIOUS_VERSION = "202612272348";
    private static final String TARGET_VERSION = "202612281443";

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("D-FOP-05·37 기존 행을 보존하면서 relocation_baseline·reconcile_closed_on을 제거하고 감사 target_type을 확장한다")
    void upgrade() throws Exception {
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/field_ops_cleanup_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE field_ops_cleanup_test OWNER r002_field_ops_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE field_ops_cleanup_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "r002_field_ops_flyway", password)
                .defaultSchema("r002_field_ops")
                .schemas("r002_field_ops")
                .locations("classpath:db/common", "classpath:db/migration")
                .placeholders(Map.of("tenantId", "002"));

        var previous = config.target(PREVIOUS_VERSION).load();
        previous.migrate();
        var db = JdbcClient.create(previous.getConfiguration().getDataSource());

        db.sql("""
                INSERT INTO relocation_baseline(
                    baseline_id, baseline_version, period_start, period_end, station_scope,
                    monthly_avg_count, contract_fte, monthly_labor_cost, evidence,
                    effective_date, registered_by, request_key)
                VALUES (
                    'base-1', 1, '2026-01-01', '2026-06-30', '전체 대여소',
                    100.00, 2.50, 5000000, '계약서',
                    '2026-07-01', 'admin-1', 'req-1')
                """).update();
        db.sql("""
                INSERT INTO tenant_snapshot(
                    singleton_id, current_status, applied_no, applied_at, latest_change_no,
                    history_checked_no, closure_applied_no, closure_reflected_at,
                    cleanup_done_at, reconcile_closed_on)
                VALUES (1, 'ENDED', 5, now(), 5, 5, 5, now(), now(), '2026-12-27')
                """).update();
        db.sql("""
                INSERT INTO assignment_audit(request_id, operator_id, target_type, target_id, before_value, after_value)
                VALUES ('req-old', 'admin-1', 'REGIONS', 'center-1', '[]'::jsonb, '[]'::jsonb)
                """).update();

        config.target(TARGET_VERSION).load().migrate();

        assertThat(db.sql("""
                SELECT count(*) FROM pg_tables
                 WHERE schemaname = 'r002_field_ops'
                   AND tablename = 'relocation_baseline'
                """).query(Integer.class).single()).isZero();
        assertThat(db.sql("""
                SELECT count(*) FROM information_schema.columns
                 WHERE table_schema = 'r002_field_ops'
                   AND table_name = 'tenant_snapshot'
                   AND column_name = 'reconcile_closed_on'
                """).query(Integer.class).single()).isZero();
        assertThat(db.sql("""
                SELECT count(*) FROM tenant_snapshot
                 WHERE singleton_id = 1
                   AND current_status = 'ENDED'
                   AND closure_applied_no = 5
                   AND cleanup_done_at IS NOT NULL
                """).query(Integer.class).single()).isOne();

        assertThatThrownBy(() -> db.sql("""
                UPDATE tenant_snapshot
                   SET closure_applied_no = NULL, closure_reflected_at = NULL
                 WHERE singleton_id = 1
                """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_tenant_cleanup");

        db.sql("""
                INSERT INTO assignment_audit(request_id, operator_id, target_type, target_id, before_value, after_value)
                VALUES ('req-dep', 'admin-1', 'DEPARTURE_TIMES', '002', '[]'::jsonb, '["09:00"]'::jsonb)
                """).update();
        assertThat(db.sql("SELECT count(*) FROM assignment_audit")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);

        assertThatThrownBy(() -> db.sql("""
                INSERT INTO assignment_audit(request_id, operator_id, target_type, target_id, before_value, after_value)
                VALUES ('req-bad', 'admin-1', 'UNKNOWN', '002', '[]'::jsonb, '[]'::jsonb)
                """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_assignment_audit_target_type");

        String etaComment = db.sql("""
                SELECT col_description('r002_field_ops.visit'::regclass, attnum)
                  FROM pg_attribute
                 WHERE attrelid = 'r002_field_ops.visit'::regclass
                   AND attname = 'eta_at'
                """).query(String.class).single();
        assertThat(etaComment).contains("D-FOP-27·37");
    }
}
