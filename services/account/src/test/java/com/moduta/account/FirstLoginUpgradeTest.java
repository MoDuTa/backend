package com.moduta.account;

import static org.assertj.core.api.Assertions.*;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ACC-30 이관 회원 첫 로그인. 보관 연수 열이 생기기 전의 등록을 유지한다. */
@IntegrationTest
@SpringBootTest
class FirstLoginUpgradeTest {
    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("F-ACC-30 D-ACC-80 기간 미수신 지역의 불일치와 다른 키 버전은 유효한 지역의 정상 전환을 막지 않는다")
    void upgrade() throws Exception {
        withRegistrations(url, password, config -> {
            var db = JdbcClient.create(config.getDataSource());
            db.sql(
                            "UPDATE migration_match SET identity_key=repeat('e',64),identity_key_version=2 WHERE tenant_id='002'")
                    .update();
            config.target("202612292211").load().migrate();
            verify(db);
        });
    }

    interface Scenario {
        void verify(org.flywaydb.core.api.configuration.FluentConfiguration config) throws Exception;
    }

    static void withRegistrations(String url, String password, Scenario test) throws Exception {
        String target = url.replaceFirst("/moduta(?=[?]|$)", "/account_first_login_test");
        assertThat(target).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE account_first_login_test OWNER central_account_flyway");
            try {
                var config = Flyway.configure()
                        .dataSource(target, "central_account_flyway", password)
                        .defaultSchema("central_account")
                        .schemas("central_account")
                        .locations("classpath:db/common", "classpath:db/migration");
                config.target("202612291117").load().migrate();
                var fixture = new org.springframework.core.io.ClassPathResource("sql/migration/registrations.sql")
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                        .replace(
                                ",retention_years,retention_final_id,retention_previous_id,retention_source_version",
                                "")
                        .replace(",3,'f1','roster','v1'", "");
                JdbcClient.create(config.getDataSource()).sql(fixture).update();
                test.verify(config);
            } finally {
                statement.execute("DROP DATABASE account_first_login_test");
            }
        }
    }

    private void verify(JdbcClient db) {
        db.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 day' WHERE tenant_id='001'")
                .update();
        db.sql(
                        "UPDATE migration_source SET retention_years=1,retention_final_id='f1',retention_previous_id='roster',retention_source_version='v1' WHERE tenant_id='001'")
                .update();
        assertThat(db.sql("SELECT identity_key_version FROM first_login_key_versions('pending',1,1)")
                        .query(Long.class)
                        .single())
                .isOne();
        assertThat(db.sql(
                                "UPDATE account SET status='ACTIVE',joined_at=clock_timestamp(),login_id='demo01',password_hash='$argon2id$v=19$fixture' WHERE account_id='pending'")
                        .update())
                .isOne();
        assertThat(db.sql(
                                "SELECT count(*) FROM migration_request WHERE tenant_id='002' AND hold_reason IS NULL AND first_login_event_id IS NULL")
                        .query(Integer.class)
                        .single())
                .isOne();
    }
}
