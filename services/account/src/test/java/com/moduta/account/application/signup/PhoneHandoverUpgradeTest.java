package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.ACC_PHONE_UNAVAILABLE;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import java.time.Instant;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ACC-32 시민 전화번호 변경 A3. 기간 열 추가 전 이관된 회원의 열린 건을 보호한다. */
@IntegrationTest
@SpringBootTest
class PhoneHandoverUpgradeTest {
    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Test
    @DisplayName("F-ACC-32 D-ACC-93 한 지역만 보관 기간을 받은 계정은 원천과 번호를 남기고 전체 거절한다")
    void missingPeriod() throws Exception {
        String target = url.replaceFirst("/moduta(?=[?]|$)", "/account_phone_transfer_test");
        assertThat(target).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE account_phone_transfer_test OWNER central_account_flyway");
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
                config.target("latest").load().migrate();
                db.sql("""
                    UPDATE migration_source SET retention_years=1,retention_final_id='f1',retention_previous_id='roster',
                    retention_source_version='v1' WHERE tenant_id='001'
                    """).update();
                var handover = new PhoneHandover(
                        db, mock(CloseMigration.class), mock(FirstLoginRegistrations.class), mock(Outbox.class));
                assertThatThrownBy(() -> handover.prepare("pending", Instant.now()))
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.getErrorCode()).isEqualTo(ACC_PHONE_UNAVAILABLE));
                assertThat(db.sql(
                                        "SELECT count(*) FROM migration_request WHERE status='REGISTERED' AND account_id='pending'")
                                .query(Integer.class)
                                .single())
                        .isEqualTo(2);
                assertThat(db.sql("SELECT phone_key FROM citizen_profile WHERE account_id='pending'")
                                .query(String.class)
                                .single())
                        .isEqualTo("a".repeat(64));
                // D-ACC-80. 같은 확정 시각에 한 건은 만료 정각, 다른 한 건은 만료 1마이크로초 전이다.
                db.sql("""
                    UPDATE migration_source SET retention_years=1,retention_final_id='f1',retention_previous_id='roster',
                    retention_source_version='v1' WHERE tenant_id='002'
                    """).update();
                db.sql("""
                    UPDATE tenant_followup SET service_opened_at=timestamptz '2025-01-01 00:00:00+09'
                      + CASE WHEN tenant_id='001' THEN interval '0' ELSE interval '1 microsecond' END
                    """).update();
                var plan = handover.prepare("pending", Instant.parse("2025-12-31T15:00:00Z"));
                assertThat(plan.expired()).containsExactly(new PhoneHandover.Expired("001", "001"));
                assertThat(plan.requests()).containsOnly(entry("002", java.util.List.of("002")));
            } finally {
                statement.execute("DROP DATABASE account_phone_transfer_test");
            }
        }
    }
}
