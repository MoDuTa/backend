package com.moduta.simulator;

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
import org.springframework.jdbc.core.simple.JdbcClient;

/** S1 사건 기록 보내기. 미전송 사건이 남아 있는 직전 판에서 지자체 컬럼을 더한다. */
@IntegrationTest
@SpringBootTest
class PendingEventUpgradeTest {

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("D-SIM-43 어느 지자체의 것인지 모르는 사건이 남아 있으면 짐작해 채우지 않고 멈추고, 사건이 없으면 단말을 그대로 두고 적용한다")
    void addsTenant() throws Exception {
        // 공통 도우미(#172)가 생기기 전까지 같은 시험 컨테이너의 별도 DB에서만 적용한다
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/simulator_event_tenant_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE simulator_event_tenant_test OWNER central_simulator_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE simulator_event_tenant_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "central_simulator_flyway", password)
                .defaultSchema("central_simulator")
                .schemas("central_simulator")
                .locations("classpath:db/common", "classpath:db/migration");
        var previous = config.target("202612241716").load();
        previous.migrate();
        var db = JdbcClient.create(previous.getConfiguration().getDataSource());
        db.sql("""
                INSERT INTO central_simulator.virtual_device
                    (device_id, public_key, key_fingerprint, private_key_enc, enc_key_id, booted_at, last_event_seq)
                VALUES ('old', decode(repeat('01', 32), 'hex'), repeat('a', 64), decode(repeat('01', 60), 'hex'), 'v1',
                        now(), 1)
                """).update();
        // 대여 없이 잠근 뒤 식별번호를 뗐으면 대여 번호도 연결된 자전거도 없다
        db.sql("""
                INSERT INTO central_simulator.pending_event
                    (device_id, event_seq, event_type, boot_no, elapsed_ms, signed_body, signature, occurred_at)
                VALUES ('old', 1, 'LOCK_RESULT', 1, 0, '\\x01', decode(repeat('01', 64), 'hex'), now())
                """).update();

        var candidate = config.target("202612281538").load();
        assertThatThrownBy(candidate::migrate)
                .isInstanceOf(FlywayException.class)
                .rootCause()
                .hasMessageContaining("tenant_id");
        assertThat(count(db, "pending_event")).isOne();

        db.sql("DELETE FROM central_simulator.pending_event").update();
        candidate.migrate();
        assertThat(count(db, "virtual_device")).isOne();
        assertThat(count(db, "pending_event")).isZero();
    }

    private static int count(JdbcClient db, String table) {
        return db.sql("SELECT count(*) FROM central_simulator." + table)
                .query(Integer.class)
                .single();
    }
}
