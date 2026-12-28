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

/** F-ACC-01 시민 전화번호 회원가입. 기존 회원이 있는 직전 판에서 생년월일 컬럼을 추가한다. */
@IntegrationTest
@SpringBootTest
class CitizenProfileUpgradeTest {
    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("F-ACC-01 기존 회원의 이름·번호를 유지하고 생년월일은 비워 둔다")
    void upgrade() throws Exception {
        // 공통 도우미(#172)가 생기기 전까지 같은 시험 컨테이너의 별도 DB에서만 적용한다.
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/account_birth_date_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE account_birth_date_test OWNER central_account_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE account_birth_date_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "central_account_flyway", password)
                .defaultSchema("central_account")
                .schemas("central_account")
                .locations("classpath:db/common", "classpath:db/migration");
        var previous = config.target("202612231501").load();
        previous.migrate();
        var db = JdbcClient.create(previous.getConfiguration().getDataSource());
        db.sql("""
                INSERT INTO account(account_id,role_code,status,joined_at,login_id,password_hash)
                VALUES ('old','CITIZEN','ACTIVE',now(),'olduser','$argon2id$v=19$fixture')
                """).update();
        db.sql("""
                INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,
                    verified_at,identity_key,identity_key_version,identity_key_source,name_cipher)
                VALUES ('old','CITIZEN',repeat('a',64),1,decode(repeat('01',40),'hex'),now(),
                    repeat('b',64),1,'PHONE_NAME',decode(repeat('01',42),'hex'))
                """).update();

        config.target("202612280957").load().migrate();
        assertThat(db.sql("""
                SELECT count(*) FROM citizen_profile JOIN account USING (account_id)
                WHERE account_id='old' AND status='ACTIVE' AND phone_key=repeat('a',64)
                    AND identity_key=repeat('b',64) AND identity_key_source='PHONE_NAME'
                    AND birth_date_key IS NULL AND birth_date_key_version IS NULL AND birth_date_cipher IS NULL
                """).query(Integer.class).single()).isOne();
        assertThatThrownBy(() -> db.sql("UPDATE citizen_profile SET birth_date_key_version=1")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_citizen_profile_birth_date_key_version");
        assertThatThrownBy(() -> db.sql("UPDATE citizen_profile SET birth_date_cipher=decode(repeat('01',40),'hex')")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_citizen_profile_birth_date");
        assertThatThrownBy(() -> db.sql("""
                UPDATE citizen_profile SET birth_date_cipher=decode('01','hex'),
                    birth_date_key=repeat('c',64),birth_date_key_version=1
                """).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_citizen_profile_birth_date_cipher");
    }
}
