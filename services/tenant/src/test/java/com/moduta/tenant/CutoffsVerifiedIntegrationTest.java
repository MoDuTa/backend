package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import java.sql.DriverManager;
import java.time.LocalDate;
import org.flywaydb.core.Flyway;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-TNT-12 정리 확인 · D-TNT-51 철거 전 마감 대조 증빙 조회 */
@SpringBootTest
@IntegrationTest
@Import(RedisTestConfiguration.class)
class CutoffsVerifiedIntegrationTest {
    private static final LocalDate CUTOFF = LocalDate.of(2027, 1, 15);

    @Autowired
    JdbcClient jdbc;

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("F-TNT-12 새 DB에서 정리 완료일(KST)과 일치하는 적립·대여 통계 최신 증빙만 판정한다")
    void freshDatabase() {
        seed(jdbc);
        verifyCutoffs(jdbc);
    }

    @Test
    @DisplayName("F-TNT-12 직전 판에서 업그레이드해도 과거 FIELD_OPS의 성공과 실패 이력은 그대로 남고 판정에서 빠진다")
    void upgrade() throws Exception {
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/tenant_cutoff_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE tenant_cutoff_test OWNER central_tenant_flyway");
            try {
                var config = Flyway.configure()
                        .dataSource(upgradeUrl, "central_tenant_flyway", password)
                        .defaultSchema("central_tenant")
                        .schemas("central_tenant")
                        .locations("classpath:db/common", "classpath:db/migration");
                var previous = config.target("202612301511").load();
                previous.migrate();
                var db = JdbcClient.create(previous.getConfiguration().getDataSource());
                seed(db);
                var before = db.sql("SELECT * FROM decommission_check_history ORDER BY check_id")
                        .query()
                        .listOfRows();
                assertThat(db.sql("SELECT cutoffs_verified('002', DATE '2027-01-14')")
                                .query(Boolean.class)
                                .single())
                        .isFalse();

                config.target("202612310840").load().migrate();
                assertThat(db.sql("SELECT * FROM decommission_check_history ORDER BY check_id")
                                .query()
                                .listOfRows())
                        .isEqualTo(before);
                verifyCutoffs(db);
            } finally {
                statement.execute("DROP DATABASE tenant_cutoff_test");
            }
        }
    }

    private static void seed(JdbcClient db) {
        // UTC 1월 14일 15시는 한국 시간으로 1월 15일 0시다.
        db.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,status_reason,status_actor_role,termination_type,ended_at,cleanup_completed_at,
                    deployment_status,master_issuance_status)
                SELECT id,id,id,35,125,36,126,'ENDED','종료','CENTRAL_MASTER','NORMAL','2027-01-13 12:00+00',
                    CASE WHEN id <> '004' THEN TIMESTAMPTZ '2027-01-14 15:00+00' END,'COMPLETED','ISSUED'
                FROM (VALUES ('001'),('002'),('003'),('004'),('005')) AS ids(id)
                """).update();
        for (String id : new String[] {"001", "002", "003", "004"}) {
            recordCheck(db, id, "MILEAGE", "PASS", CUTOFF);
            if (!id.equals("003")) {
                recordCheck(db, id, "RENTAL", "PASS", CUTOFF);
            }
        }
        recordCheck(db, "002", "FIELD_OPS", "FAIL", CUTOFF.minusDays(1));
        recordCheck(db, "003", "FIELD_OPS", "PASS", CUTOFF.minusDays(1));
        recordCheck(db, "005", "RENTAL", "PASS", CUTOFF);
    }

    private static void verifyCutoffs(JdbcClient db) {
        assertThat(db.sql("SELECT to_regprocedure('cutoffs_verified(varchar,date)') IS NULL")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(verified(db, "001")).isTrue();
        assertThat(verified(db, "002")).isTrue();
        assertThat(verified(db, "003")).as("FIELD_OPS로 대여 통계를 대체할 수 없다").isFalse();
        recordCheck(db, "003", "RENTAL", "PASS", CUTOFF);
        assertThat(verified(db, "003")).isTrue();
        assertThat(verified(db, "004")).as("정리 완료 전").isFalse();
        assertThat(verified(db, "005")).as("마일리지 적립 누락").isFalse();
        assertThat(verified(db, "999")).as("없는 지자체").isFalse();

        for (String target : new String[] {"MILEAGE", "RENTAL"}) {
            recordCheck(db, "001", target, "FAIL", CUTOFF);
            assertThat(verified(db, "001")).as("%s 최신 시도 실패", target).isFalse();
            recordCheck(db, "001", target, "PASS", CUTOFF.minusDays(1));
            assertThat(verified(db, "001")).as("%s 마감일 불일치", target).isFalse();
            recordCheck(db, "001", target, "PASS", CUTOFF);
            assertThat(verified(db, "001")).isTrue();
            recordCheck(db, "001", target, "PENDING", null);
            assertThat(verified(db, "001")).as("%s 응답 대기", target).isFalse();
            recordCheck(db, "001", target, "FAIL", CUTOFF);
            db.sql("""
                    UPDATE decommission_check_history SET status='PASS', deadline_on=?, checked_at=clock_timestamp()
                    WHERE tenant_id='001' AND target_key=? AND status='PENDING'
                    """).params(CUTOFF, target).update();
            assertThat(verified(db, "001")).as("%s 이전 시도의 늦은 성공", target).isFalse();
            recordCheck(db, "001", target, "PASS", CUTOFF);
            assertThat(verified(db, "001")).isTrue();
        }
    }

    private static boolean verified(JdbcClient db, String id) {
        return db.sql("SELECT cutoffs_verified(?)")
                .param(id)
                .query(Boolean.class)
                .single();
    }

    private static void recordCheck(
            JdbcClient db, String id, String target, String status, @Nullable LocalDate deadline) {
        db.sql("""
                INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,deadline_on,evidence_ref,checked_at)
                VALUES (?,?,?,?,?,'proof',CASE WHEN ? <> 'PENDING' THEN now() END)
                """)
                .params(id, target.equals("MILEAGE") ? "MILEAGE" : "STATISTICS", target, status, deadline, status)
                .update();
    }
}
