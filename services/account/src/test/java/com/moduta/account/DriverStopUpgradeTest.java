package com.moduta.account;

import static org.assertj.core.api.Assertions.*;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ACC-15 배송기사 계정 조회. 기존 중지 요청의 확정 사유를 보존한다. */
@IntegrationTest
@SpringBootTest
class DriverStopUpgradeTest {
    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("F-ACC-23 D-ACC-88 이전 판에서 승인된 중지 요청의 사유는 재개해도 ADMIN이다")
    void upgrade() throws Exception {
        // 공통 도우미(#172)가 생기기 전까지 같은 시험 컨테이너의 별도 DB에서만 적용한다.
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/account_stop_reason_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE account_stop_reason_test OWNER central_account_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE account_stop_reason_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "central_account_flyway", password)
                .defaultSchema("central_account")
                .schemas("central_account")
                .locations("classpath:db/common", "classpath:db/migration");
        var previous = config.target("202612281550").load();
        previous.migrate();
        var db = JdbcClient.create(previous.getConfiguration().getDataSource());
        db.sql("""
            INSERT INTO account(account_id,tenant_id,role_code,status,stop_reason,login_id)
            VALUES ('driver','001','DRIVER','STOPPED','ADMIN','drv_001_0001')
            """).update();
        db.sql("""
            INSERT INTO driver_stop_request(stop_id,tenant_id,driver_id,actor_id,status,reason,first_deadline)
            VALUES ('old','001','driver','actor','CONFIRMED','승인',now())
            """).update();
        config.target("202612282219").load().migrate();
        db.sql("UPDATE driver_stop_request SET resumed_at=now(),resume_version=2 WHERE stop_id='old'")
                .update();
        assertThat(db.sql("SELECT confirmed_reason FROM driver_stop_request WHERE stop_id='old'")
                        .query(String.class)
                        .single())
                .isEqualTo("ADMIN");
        assertThatThrownBy(() -> db.sql("UPDATE driver_stop_request SET confirmed_reason='TERMINATED'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
