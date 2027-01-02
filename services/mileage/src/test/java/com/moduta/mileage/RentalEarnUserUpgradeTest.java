package com.moduta.mileage;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** D-MIL-50 회원 번호를 비울 수 있게 하는 판을 이미 처리한 대여가 있는 DB에 적용한다. */
@IntegrationTest
@SpringBootTest
class RentalEarnUserUpgradeTest {

    private static final String PREVIOUS_VERSION = "202612291600";
    private static final String TARGET_VERSION = "202612301710";

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("D-MIL-50 적립 대기이거나 처리를 끝냈거나 탈퇴로 처리한 기존 대여가 있어도 적용되고 회원 번호와 결과가 그대로 남는다")
    void upgrade() throws Exception {
        // 공통 도우미(#172)가 생기기 전까지 같은 시험 컨테이너의 별도 DB에서만 적용한다
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/mileage_earn_user_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE mileage_earn_user_test OWNER central_mileage_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE mileage_earn_user_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "central_mileage_flyway", password)
                .defaultSchema("central_mileage")
                .schemas("central_mileage")
                .locations("classpath:db/common", "classpath:db/migration");
        var previous = config.target(PREVIOUS_VERSION).load();
        previous.migrate();
        var db = JdbcClient.create(previous.getConfiguration().getDataSource());
        db.sql("""
                INSERT INTO rental_earn (
                    rental_id, tenant_id, user_id, status, is_waiting_budget, received_at, source,
                    first_received_at, first_record_date, first_end_reason, end_reason, is_late_return,
                    ride_started_at, rent_station_id, skip_reason, rent_paid, return_paid, processed_at
                )
                SELECT v.rental_id, '001', v.user_id, v.status, v.status = 'WAITING', now(), 'EVENT',
                       now(), DATE '2026-12-01', 'RETURNED', 'RETURNED', false,
                       now(), '001-S1', v.skip_reason, v.paid, v.paid,
                       CASE WHEN v.status = 'DONE' THEN now() END
                FROM (VALUES ('waiting', 'U1', 'WAITING', NULL, NULL::integer),
                             ('judged', 'U2', 'DONE', NULL, 0),
                             ('withdrawn', 'U3', 'DONE', 'WITHDRAWN', 0))
                     AS v (rental_id, user_id, status, skip_reason, paid)
                """).update();

        config.target(TARGET_VERSION).load().migrate();

        assertThat(db.sql("""
                        SELECT rental_id || ':' || user_id || ':' || status || ':' || coalesce(skip_reason, '-')
                        FROM rental_earn
                        """).query(String.class).list())
                .containsExactlyInAnyOrder("waiting:U1:WAITING:-", "judged:U2:DONE:-", "withdrawn:U3:DONE:WITHDRAWN");
        assertThat(db.sql("""
                        SELECT convalidated FROM pg_constraint
                        WHERE conname = 'ck_earn_user' AND conrelid = 'rental_earn'::regclass
                        """).query(Boolean.class).single()).isTrue();
    }
}
