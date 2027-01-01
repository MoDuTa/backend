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

/** F-ACC-06 시민 비밀번호 재설정·F-ACC-33 시민 계정 복구. 전환 전에 발급한 문자를 설치와 사후 결합하지 않는다. */
@IntegrationTest
@SpringBootTest
class SmsInstallationUpgradeTest {
    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("R-ACC-04 설치 검증 도입 전 확인·소비 기록을 유지하고 기존 요청에 새 키를 붙이지 않는다")
    void upgrade() throws Exception {
        String target = url.replaceFirst("/moduta(?=[?]|$)", "/account_installation_test");
        assertThat(target).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE account_installation_test OWNER central_account_flyway");
            try {
                var config = Flyway.configure()
                        .dataSource(target, "central_account_flyway", password)
                        .defaultSchema("central_account")
                        .schemas("central_account")
                        .locations("classpath:db/common", "classpath:db/migration");
                var previous = config.target("202612312239").load();
                previous.migrate();
                var db = JdbcClient.create(previous.getConfiguration().getDataSource());
                db.sql("""
                    INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,
                        created_at,expires_at,verified_at,used_at)
                    SELECT purpose,repeat('a',64),1,purpose,repeat('b',64),now(),now()+interval '5 minutes',
                        now(),CASE WHEN purpose='RECOVERY' THEN now() END
                    FROM unnest(ARRAY['RESET','RECOVERY']) purpose
                    """).update();
                config.target("202612312339").load().migrate();
                assertThat(db.sql("""
                    SELECT count(*) FROM phone_challenge WHERE verified_at IS NOT NULL
                     AND (used_at IS NOT NULL)=(purpose='RECOVERY') AND installation_cipher IS NULL
                     AND installation_nonces IS NULL AND binding_hash=repeat('b',64)
                    """).query(Integer.class).single()).isEqualTo(2);
                assertThatThrownBy(() -> db.sql("""
                    UPDATE phone_challenge SET installation_cipher=decode(repeat('01',40),'hex') WHERE purpose='RESET'
                    """).update()).isInstanceOf(DataIntegrityViolationException.class);
            } finally {
                statement.execute("DROP DATABASE account_installation_test");
            }
        }
    }
}
