package com.moduta.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PAY-10 기존 서비스 결제 저장. 기존 기관 식별값이 없는 직전 판에 컬럼을 더한다. */
@PaymentTest
class MigratedPaymentUpgradeTest {

    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("D-PAY-27 어느 기관의 것인지 모르는 결제가 남아 있으면 짐작해 채우지 않고 멈추고, 결제가 없으면 적용한다")
    void addsLegacyOrg() throws Exception {
        // 공통 도우미(#172)가 생기기 전까지 같은 시험 컨테이너의 별도 DB에서만 적용한다
        String upgradeUrl = url.replaceFirst("/moduta(?=[?]|$)", "/payment_legacy_org_test");
        assertThat(upgradeUrl).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE payment_legacy_org_test OWNER central_payment_flyway");
            try {
                verifyMigration(upgradeUrl);
            } finally {
                statement.execute("DROP DATABASE payment_legacy_org_test");
            }
        }
    }

    private void verifyMigration(String upgradeUrl) {
        var config = Flyway.configure()
                .dataSource(upgradeUrl, "central_payment_flyway", password)
                .defaultSchema("central_payment")
                .schemas("central_payment")
                .locations("classpath:db/common", "classpath:db/migration");
        var previous = config.target("202612301020").load();
        previous.migrate();
        var db = JdbcClient.create(previous.getConfiguration().getDataSource());
        db.sql("""
                INSERT INTO central_payment.migrated_payment
                    (payment_id, reflect_request_id, tenant_id, user_id, source_system_id, legacy_payment_id,
                     product_name, amount, closed_at, closed_at_precision, legacy_method, method_type, content_hash)
                VALUES ('P1', 'R1', '001', 'U1', 'SYS_0001', '701572', '정기권', 40000, now(), 'SECOND', 'CARD', 'CARD',
                        repeat('a', 64))
                """).update();

        var candidate = config.target("202612311036").load();
        assertThatThrownBy(candidate::migrate)
                .isInstanceOf(FlywayException.class)
                .rootCause()
                .hasMessageContaining("legacy_org_id");
        assertThat(count(db)).isOne();

        db.sql("DELETE FROM central_payment.migrated_payment").update();
        candidate.migrate();
        assertThat(count(db)).isZero();
    }

    private static int count(JdbcClient db) {
        return db.sql("SELECT count(*) FROM central_payment.migrated_payment")
                .query(Integer.class)
                .single();
    }
}
