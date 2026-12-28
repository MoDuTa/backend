package com.moduta.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** D-STT-21 기존 행이 있는 V1 판에서 재배치 통계 테이블·제약·주석 정리 마이그레이션을 검증한다. */
@IntegrationTest
@SpringBootTest
class StatisticsSchemaCleanupUpgradeTest {
    private static final String TARGET_VERSION = "202612281442";

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("D-STT-21 재배치 테이블 3개와 대조 제약·end_date 주석을 정리하고 유효 대여 대조 행을 보존한다")
    void upgrade() throws Exception {
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/statistics_cleanup_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE statistics_cleanup_test OWNER central_statistics_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE statistics_cleanup_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "central_statistics_flyway", password)
                .defaultSchema("central_statistics")
                .schemas("central_statistics")
                .locations("classpath:db/common", "classpath:db/migration");

        var v1 = config.target("1").load();
        v1.migrate();
        var db = JdbcClient.create(v1.getConfiguration().getDataSource());

        db.sql("""
                INSERT INTO tenant_snapshot(tenant_id, tenant_name, info_change_no, current_status,
                    applied_no, applied_at, latest_change_no, history_confirmed_no, is_listed, first_active_date)
                VALUES ('001', '서울시', 1, 'ACTIVE', 2, now(), 2, 2, true, '2026-12-01')
                """).update();
        db.sql("""
                INSERT INTO tenant_status_history(tenant_id, applied_no, prev_applied_no, status, applied_at, history_source)
                VALUES ('001', 1, NULL, 'REGISTERED', now() - interval '2 days', 'EVENT'),
                       ('001', 2, 1, 'ACTIVE', now() - interval '1 day', 'EVENT')
                """).update();
        db.sql("""
                INSERT INTO tenant_active_period(tenant_id, start_date, end_date, opened_applied_no, closed_applied_no)
                VALUES ('001', '2026-12-01', NULL, 2, NULL)
                """).update();
        db.sql("""
                INSERT INTO relocation_daily(tenant_id, work_date, visit_count, moved_bike_count)
                VALUES ('001', '2026-12-27', 3, 12)
                """).update();
        db.sql("""
                INSERT INTO relocation_standard(tenant_id, standard_version, apply_start_date,
                    monthly_avg_visits, contract_fte, monthly_labor_cost, copy_source)
                VALUES ('001', 1, '2026-12-01', 100.00, 2.00, 4000000, 'EVENT')
                """).update();
        db.sql("""
                INSERT INTO recon_run(tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, source_count, before_count, after_count, finished_at)
                VALUES ('001', 'RENTAL', '2026-12-27', '2026-12-28', 'DAILY', 'DONE', 10, 10, 10, now())
                """).update();
        db.sql("""
                INSERT INTO recon_run(tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, source_count, before_count, after_count,
                    source_quantity, before_quantity, after_quantity, finished_at)
                VALUES ('001', 'RELOCATION', '2026-12-27', '2026-12-28', 'DAILY', 'DONE', 3, 3, 3, 12, 12, 12, now())
                """).update();
        Long relocReconId = db.sql("SELECT recon_id FROM recon_run WHERE recon_kind = 'RELOCATION'")
                .query(Long.class)
                .single();
        db.sql("""
                INSERT INTO reflected_visit(tenant_id, visit_id, work_date, moved_bike_count, is_counted, reflect_source, recon_id)
                VALUES ('001', 'visit-1', '2026-12-27', 12, true, 'EVENT', ?)
                """).param(relocReconId).update();
        db.sql("""
                INSERT INTO recon_pending(tenant_id, recon_kind, target_date, pending_reason)
                VALUES ('001', 'RENTAL', '2026-12-26', 'RETRY')
                """).update();
        db.sql("""
                INSERT INTO recon_scope(tenant_id, source_service, scope_status)
                VALUES ('001', 'RENTAL', 'ACTIVE'),
                       ('001', 'FIELD_OPS', 'ACTIVE')
                """).update();

        // 재배치 대조 행이 남아 있으면 제약 축소 마이그레이션이 임의 삭제하지 않고 실패한다.
        var candidate = config.target(TARGET_VERSION).load();
        assertThatThrownBy(candidate::migrate)
                .isInstanceOf(FlywayException.class)
                .rootCause()
                .hasMessageContaining("ck_recon_kind");

        db.sql("DELETE FROM recon_run WHERE recon_kind = 'RELOCATION'").update();
        db.sql("DELETE FROM recon_scope WHERE source_service = 'FIELD_OPS'").update();

        candidate.migrate();
        candidate.validate();

        assertThat(db.sql("""
                SELECT tablename FROM pg_tables
                 WHERE schemaname = 'central_statistics'
                   AND tablename NOT IN ('flyway_schema_history', 'shedlock')
                 ORDER BY tablename
                """).query(String.class).list())
                .containsExactly(
                        "daily_user",
                        "recon_pending",
                        "recon_run",
                        "recon_scope",
                        "reflected_rental",
                        "tenant_active_period",
                        "tenant_snapshot",
                        "tenant_status_history",
                        "usage_daily");

        assertThat(db.sql("""
                SELECT count(*) FROM information_schema.columns
                 WHERE table_schema = 'central_statistics'
                   AND table_name = 'recon_run'
                   AND column_name IN ('source_quantity', 'before_quantity', 'after_quantity')
                """).query(Integer.class).single()).isZero();

        assertThat(db.sql("SELECT count(*) FROM recon_run WHERE recon_kind = 'RENTAL'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(db.sql("SELECT count(*) FROM recon_pending WHERE recon_kind = 'RENTAL'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(db.sql("SELECT count(*) FROM recon_scope WHERE source_service = 'RENTAL'")
                        .query(Integer.class)
                        .single())
                .isOne();

        assertThatThrownBy(() -> db.sql("""
                INSERT INTO recon_run(tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, source_count, before_count, after_count, finished_at)
                VALUES ('001', 'RELOCATION', '2026-12-27', '2026-12-28', 'DAILY', 'DONE', 1, 1, 1, now())
                """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_recon_kind");

        assertThatThrownBy(() -> db.sql("""
                INSERT INTO recon_pending(tenant_id, recon_kind, target_date, pending_reason)
                VALUES ('001', 'STANDARD', '2026-12-27', 'RETRY')
                """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_pending_kind");

        assertThatThrownBy(() -> db.sql("""
                INSERT INTO recon_scope(tenant_id, source_service, scope_status)
                VALUES ('001', 'FIELD_OPS', 'ACTIVE')
                """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_scope_status");

        String endDateComment = db.sql("""
                SELECT col_description('central_statistics.tenant_active_period'::regclass, attnum)
                  FROM pg_attribute
                 WHERE attrelid = 'central_statistics.tenant_active_period'::regclass
                   AND attname = 'end_date'
                """).query(String.class).single();
        assertThat(endDateComment).isEqualTo("활성 종료일(KST). 운영 중지·종료로 바뀐 적용 시각의 날짜. 지금 활성이면 NULL [F-STT-03]");
    }
}
