package com.moduta.rental.regional;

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

/** D-RNT-211 자리 차수. 자리 다시 잡기를 요청했는지로 저장한 대여 요청이 있는 DB에 새 판을 적용한다. */
@IntegrationTest
@SpringBootTest
class SlotSeqUpgradeTest {

    private static final String PREVIOUS_VERSION = "202612291321";
    private static final String TARGET_VERSION = "202612291613";

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("D-RNT-211 자리 다시 잡기를 요청한 대여 요청은 차수 1, 나머지는 0이 된다")
    void upgrade() throws Exception {
        // 공통 도우미(#172)가 생기기 전까지 같은 시험 컨테이너의 별도 DB에서만 적용한다
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/rental_regional_slot_seq_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE rental_regional_slot_seq_test OWNER r002_rental_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE rental_regional_slot_seq_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "r002_rental_flyway", password)
                .defaultSchema("r002_rental")
                .schemas("r002_rental")
                .locations("classpath:db/common", "classpath:db/migration")
                .placeholders(Map.of("tenantId", "002"));
        var previous = config.target(PREVIOUS_VERSION).load();
        previous.migrate();
        var db = JdbcClient.create(previous.getConfiguration().getDataSource());
        db.sql("""
                INSERT INTO rent_request (rent_request_id, user_id, bike_no, device_key, station_id, policy_version,
                                          pass_id, ride_minutes, approved_at, is_released_by_report, is_reoccupied)
                VALUES ('002-first', 'user-1', 'bike-1', decode(repeat('00', 32), 'hex'), 'station-1', 'policy-1',
                        'pass-1', 60, now(), false, false),
                       ('002-again', 'user-2', 'bike-2', decode(repeat('00', 32), 'hex'), 'station-1', 'policy-1',
                        'pass-2', 60, now(), true, true)
                """).update();

        config.target(TARGET_VERSION).load().migrate();

        assertThat(db.sql("SELECT rent_request_id || ':' || slot_seq FROM rent_request")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("002-first:0", "002-again:1");
        assertThat(db.sql("UPDATE rent_request SET slot_seq = slot_seq + 1 WHERE rent_request_id = '002-again'")
                        .update())
                .isOne();
        assertThatThrownBy(() -> db.sql("UPDATE rent_request SET slot_seq = -1").update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_request_slot_seq");

        db.sql("""
                INSERT INTO rent_request (rent_request_id, bike_no, device_key, station_id, policy_version, pass_id,
                                          ride_minutes, approved_at)
                VALUES ('002-new', 'bike-3', decode(repeat('00', 32), 'hex'), 'station-1', 'policy-1', 'pass-3', 60,
                        now())
                """).update();
        assertThat(db.sql("SELECT slot_seq FROM rent_request WHERE rent_request_id = '002-new'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }
}
