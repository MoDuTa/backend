package com.moduta.notification;

import static org.assertj.core.api.Assertions.*;

import com.moduta.common.testsupport.IntegrationTest;
import java.sql.DriverManager;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-NTF-01 알림 수신 설정. 첫 등록 전 기기 조회 색인과 동명인 기존 객체를 보호한다. */
@IntegrationTest
@SpringBootTest
class DeviceIndexUpgradeTest {
    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @ParameterizedTest
    @ValueSource(strings = {"matching", "wrongKey", "otherComment"})
    @DisplayName("F-NTF-01 같은 색인은 재사용하고 정의나 설명이 다르면 기존 객체를 보존한 채 적용을 중단한다")
    void existingIndex(String scenario) throws Exception {
        String target = url.replaceFirst("/moduta(?=[?]|$)", "/notification_device_upgrade");
        assertThat(target).isNotEqualTo(url);
        try (var db = DriverManager.getConnection(url, "test", "test");
                var admin = db.createStatement()) {
            admin.execute("CREATE DATABASE notification_device_upgrade OWNER central_notification_flyway");
            try {
                verifyUpgrade(target, scenario);
            } finally {
                admin.execute("DROP DATABASE notification_device_upgrade");
            }
        }
    }

    private void verifyUpgrade(String target, String scenario) {
        var config = Flyway.configure()
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(target, "central_notification_flyway", password)
                .defaultSchema("central_notification")
                .schemas("central_notification")
                .locations("classpath:db/common", "classpath:db/migration");
        var previous = config.target("202701010941").load();
        previous.migrate();
        var jdbc = JdbcClient.create(previous.getConfiguration().getDataSource());
        jdbc.sql(
                        scenario.equals("wrongKey")
                                ? "CREATE INDEX ix_app_preference_device ON app_preference(revision)"
                                : "CREATE INDEX ix_app_preference_device ON app_preference(device_id)")
                .update();
        if (scenario.equals("otherComment")) {
            jdbc.sql("COMMENT ON INDEX ix_app_preference_device IS 'existing'").update();
        }
        String state = """
                SELECT indexrelid::bigint AS oid, pg_get_indexdef(indexrelid) AS definition,
                       obj_description(indexrelid, 'pg_class') AS description
                FROM pg_index WHERE indexrelid = 'ix_app_preference_device'::regclass
                """;
        var before = jdbc.sql(state).query().singleRow();
        var upgrade = config.target("202701021605").load();
        if (scenario.equals("matching")) {
            upgrade.migrate();
            assertThat(upgrade.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.sql(state).query().singleRow())
                    .containsEntry("oid", before.get("oid"))
                    .containsEntry("description", "device_cursor가 없을 때 계정 전환을 포함해 기기별 최대 revision 조회");
        } else {
            assertThatThrownBy(upgrade::migrate)
                    .isInstanceOf(FlywayException.class)
                    .hasStackTraceContaining("Check central_notification.ix_app_preference_device");
            assertThat(jdbc.sql(state).query().singleRow()).isEqualTo(before);
        }
    }
}
