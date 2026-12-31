package com.moduta.account;

import static org.assertj.core.api.Assertions.*;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ACC-08 시민 내 정보 조회 · F-ACC-23 지자체 상태 변경 반영. 구버전의 종료 안내를 대조한다. */
@IntegrationTest
@SpringBootTest
class MigrationNoticeUpgradeTest {
    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("F-ACC-08·23 구버전 명단과 안내를 보존하되 종료 뒤 첫 로그인한 회원은 해당 원천의 본인 대조가 필요하다")
    void legacyNotice() throws Exception {
        String target = url.replaceFirst("/moduta(?=[?]|$)", "/account_notice_test");
        assertThat(target).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE account_notice_test OWNER central_account_flyway");
            try {
                var config = Flyway.configure()
                        .dataSource(target, "central_account_flyway", password)
                        .defaultSchema("central_account")
                        .schemas("central_account")
                        .locations("classpath:db/common", "classpath:db/migration");
                var previous = config.target("202612291117").load();
                previous.migrate();
                var db = JdbcClient.create(previous.getConfiguration().getDataSource());
                var fixture = new org.springframework.core.io.ClassPathResource("sql/migration/registrations.sql")
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                        .replace(
                                ",retention_years,retention_final_id,retention_previous_id,retention_source_version",
                                "")
                        .replace(",3,'f1','roster','v1'", "");
                db.sql(fixture).update();
                verify(config, db);
            } finally {
                statement.execute("DROP DATABASE account_notice_test");
            }
        }
    }

    private void verify(FluentConfiguration config, JdbcClient db) {
        // 002에서 정상 전환할 수 있지만, 종료하는 001은 본인 대조가 일치하지 않는다.
        db.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE tenant_id='001'")
                .update();
        db.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 year'")
                .update();
        db.sql("UPDATE tenant_followup SET applied_no=3,latest_no=4,ended_at=now() WHERE tenant_id='001'")
                .update();
        db.sql("""
            INSERT INTO migration_guidance(request_id,tenant_id,legacy_org_id,org_name,service_name,ended_at,reason,contact,expires_at)
            SELECT '001',tenant_id,'ORG','가람공단','legacy',ended_at,'운영 종료','가상 문의처',now()+interval '1 month'
            FROM tenant_followup WHERE tenant_id='001'
            """).update();
        assertThat(db.sql("SELECT accept_guidance('001','ORG','batch',3,1,1,ARRAY['001'])")
                        .query(String.class)
                        .single())
                .isEqualTo("VERIFIED");
        String candidates = "SELECT account_id FROM visible_migration_notice";
        assertThat(db.sql(candidates).query(String.class).list()).containsExactly("pending");

        config.target("latest").load().migrate();
        assertThat(db.sql(candidates).query(String.class).list()).isEmpty();
        db.sql("""
            UPDATE migration_source SET retention_years=3,retention_final_id='f1',
                 retention_previous_id='roster',retention_source_version='v1'
            """).update();
        db.sql("""
            UPDATE migration_request SET status='CLOSED',close_reason='TENANT_ENDED',closed_at=now()
            WHERE tenant_id='001'
            """).update();
        db.sql("""
            UPDATE account SET status='ACTIVE',joined_at=clock_timestamp(),login_id='demo01',
                password_hash='$argon2id$v=19$fixture' WHERE account_id='pending'
            """).update();
        assertThat(db.sql(candidates).query(String.class).list()).isEmpty();
        // 종료 건의 원천과 현재 프로필이 일치할 때만 기존 명단에서 후보를 찾는다.
        db.sql("UPDATE citizen_profile SET identity_key=repeat('e',64) WHERE account_id='pending'")
                .update();
        assertThat(db.sql(candidates).query(String.class).list()).containsExactly("pending");
        assertThat(db.sql("SELECT count(*) FROM approved_migration_notice")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(db.sql("SELECT count(*) FROM migration_guidance WHERE request_id='001' AND notice_no IS NULL")
                        .query(Integer.class)
                        .single())
                .isOne();
        // 업그레이드 뒤 두 근거와 최신 순번이 확인된 상태에서도 종료 원천을 매번 대조한다.
        db.sql("""
            UPDATE migration_scope SET notice_no=1,notice_seen_no=1,notice_hash=repeat('c',64),
                notice_checked_until=now()+interval '1 hour' WHERE tenant_id='001' AND migration_id='batch'
            """).update();
        db.sql("""
            UPDATE migration_guidance SET notice_no=1,notice_list_version=1,notice_end_no=3,
                org_approval_ref='org',privacy_check_ref='privacy',starts_at=now() WHERE request_id='001'
            """).update();
        String approved = "SELECT account_id FROM approved_migration_notice";
        assertThat(db.sql(approved).query(String.class).list()).containsExactly("pending");
        db.sql("UPDATE citizen_profile SET identity_key=repeat('b',64) WHERE account_id='pending'")
                .update();
        assertThat(db.sql(candidates).query(String.class).list()).isEmpty();
        assertThat(db.sql(approved).query(String.class).list()).isEmpty();
    }
}
