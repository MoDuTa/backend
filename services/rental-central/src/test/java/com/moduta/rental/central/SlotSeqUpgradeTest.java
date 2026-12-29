package com.moduta.rental.central;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** D-RNT-211 자리 차수. 재선점 여부로 저장한 자리와 해제 기록이 있는 DB에 새 판을 적용한다. */
@IntegrationTest
@SpringBootTest
class SlotSeqUpgradeTest {

    private static final String PREVIOUS_VERSION = "202612291404";
    private static final String TARGET_VERSION = "202612291613";

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("D-RNT-211 재선점한 자리와 해제는 차수 1, 나머지는 0이 되고 같은 번호를 차수별로 저장한다")
    void upgrade() throws Exception {
        // 공통 도우미(#172)가 생기기 전까지 같은 시험 컨테이너의 별도 DB에서만 적용한다
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/rental_central_slot_seq_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE rental_central_slot_seq_test OWNER central_rental_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE rental_central_slot_seq_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "central_rental_flyway", password)
                .defaultSchema("central_rental")
                .schemas("central_rental")
                .locations("classpath:db/common", "classpath:db/migration");
        var previous = config.target(PREVIOUS_VERSION).load();
        previous.migrate();
        var db = JdbcClient.create(previous.getConfiguration().getDataSource());
        db.sql("""
                INSERT INTO user_slot (user_id, slot_status, tenant_id, rent_request_id, is_reoccupied, occupied_at)
                VALUES ('first', 'OCCUPIED', '001', '001-first', false, now()),
                       ('again', 'OCCUPIED', '001', '001-again', true, now()),
                       ('empty', 'EMPTY', NULL, NULL, false, NULL)
                """).update();
        db.sql("""
                INSERT INTO slot_release (rent_request_id, is_reoccupied, user_id, tenant_id, release_reason,
                                          was_occupied, released_at)
                VALUES ('001-done', false, 'empty', '001', 'REQUEST_FAILED', true, now()),
                       ('001-done', true, 'empty', '001', 'REQUEST_FAILED', true, now())
                """).update();

        config.target(TARGET_VERSION).load().migrate();

        assertThat(db.sql("SELECT user_id || ':' || slot_seq FROM user_slot")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("first:0", "again:1", "empty:0");
        assertThat(db.sql("SELECT slot_seq FROM slot_release WHERE rent_request_id = '001-done' ORDER BY slot_seq")
                        .query(Integer.class)
                        .list())
                .containsExactly(0, 1);

        // 기본 키가 차수를 따라가 같은 차수는 한 건, 뒤 차수는 따로 남는다
        String insertRelease = """
                INSERT INTO slot_release (rent_request_id, slot_seq, user_id, tenant_id, release_reason,
                                          was_occupied, released_at)
                VALUES ('001-done', ?, 'empty', '001', 'REQUEST_FAILED', false, now())
                ON CONFLICT (rent_request_id, slot_seq) DO NOTHING
                """;
        assertThat(db.sql(insertRelease).param(1).update()).isZero();
        assertThat(db.sql(insertRelease).param(2).update()).isOne();
        assertThatThrownBy(() -> db.sql(insertRelease).param(-1).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_release_seq");

        db.sql("INSERT INTO user_slot (user_id) VALUES ('new')").update();
        assertThat(db.sql("SELECT slot_seq FROM user_slot WHERE user_id = 'new'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThatThrownBy(() -> db.sql("UPDATE user_slot SET slot_seq = 1 WHERE user_id = 'new'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_slot_occupied");
    }
}
