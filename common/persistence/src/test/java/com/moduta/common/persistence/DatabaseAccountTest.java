package com.moduta.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@IntegrationTest
@SpringBootTest(properties = {"moduta.service-name=station", "moduta.scope=REGION", "moduta.tenant-id=001"})
class DatabaseAccountTest {

    @Autowired
    JdbcClient jdbc;

    @Value("${spring.datasource.url}")
    String url;

    @Value("${spring.flyway.url}")
    String flywayUrl;

    @ParameterizedTest
    @ValueSource(
            strings = {
                "CREATE TABLE extra (id int)",
                "ALTER TABLE probe ADD COLUMN extra int",
                "DROP TABLE probe",
                "TRUNCATE probe"
            })
    @DisplayName("규격 5장 실행 계정은 테이블 구조를 바꾸지 못한다")
    void serviceAccountCannotChangeStructure(String sql) {
        assertThatThrownBy(() -> jdbc.sql(sql).update())
                .rootCause()
                .hasMessageMatching("(?s).*(permission denied|must be owner).*");
    }

    @Test
    @DisplayName("규격 5장 실행 계정은 자기 테이블의 행을 읽고 쓴다")
    void serviceAccountHandlesRows() {
        assertThatCode(() -> {
                    jdbc.sql("INSERT INTO probe VALUES ('a')").update();
                    jdbc.sql("UPDATE probe SET name = 'b'").update();
                    jdbc.sql("DELETE FROM probe").update();
                })
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "INSERT INTO flyway_schema_history SELECT * FROM flyway_schema_history",
                "UPDATE flyway_schema_history SET success = false",
                "DELETE FROM flyway_schema_history"
            })
    @DisplayName("규격 5장 실행 계정은 Flyway 이력을 바꾸지 못한다")
    void serviceAccountCannotChangeHistory(String sql) {
        assertThatThrownBy(() -> jdbc.sql(sql).update())
                .rootCause()
                .hasMessageContaining("permission denied for table flyway_schema_history");
    }

    @Test
    @DisplayName("설계 4.7 시험의 Flyway도 시험 컨테이너에 붙는다")
    void flywayUsesTestContainer() {
        assertThat(flywayUrl).isEqualTo(url);
    }

    @Test
    @DisplayName("규격 5장 다른 지자체의 스키마는 두 계정 모두 읽지 못한다")
    void cannotReadOtherSchema() {
        migrate("002", "local");

        for (String user : new String[] {"r001_station_app", "r001_station_flyway"}) {
            assertThatThrownBy(() -> connect(user)
                            .sql("SELECT count(*) FROM r002_station.probe")
                            .query(Integer.class)
                            .single())
                    .rootCause()
                    .hasMessageContaining("permission denied for schema r002_station");
        }
    }

    @Test
    @DisplayName("설계 4.4 Flyway 전용 실행은 구조 변경 계정으로 테이블을 만들고, 다시 돌려도 성공한다")
    void migrationOnlyRun() {
        migrate("002", "local");
        migrate("002", "local");

        assertThat(connect("r002_station_app")
                        .sql(
                                "SELECT tableowner FROM pg_tables WHERE schemaname = 'r002_station' AND tablename = 'probe'")
                        .query(String.class)
                        .single())
                .isEqualTo("r002_station_flyway");
    }

    @Test
    @DisplayName("설계 4.4 Flyway 전용 실행이 실패하면 예외로 끝난다")
    void migrationOnlyRunFails() {
        assertThatThrownBy(() -> migrate("002", "틀린 비밀번호")).rootCause().hasMessageContaining("password");
    }

    @Test
    @DisplayName("설계 4.4 Flyway 전용 실행에 접속 주소가 없으면 예외로 끝난다")
    void migrationOnlyRunWithoutUrl() {
        // 빌드가 SPRING_FLYWAY_URL을 지우지만, IDE에서 바로 돌려도 그 DB를 바꾸지 않게 틀린 비밀번호를 넣는다
        assertThatThrownBy(() -> MigrationApplication.main(new String[] {
                    "--moduta.service-name=station",
                    "--moduta.scope=REGION",
                    "--moduta.tenant-id=002",
                    "--spring.flyway.password=틀린 비밀번호"
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SPRING_FLYWAY_URL");
    }

    @Test
    @DisplayName("설계 7.2 업무 Pod는 Flyway를 돌리지 않고, 다른 스키마의 계정이면 뜨지 않는다")
    void serviceDoesNotMigrate() {
        try (ConfigurableApplicationContext service = startService("bike", "r001_bike_app")) {
            assertThat(service.containsBean("flyway")).isFalse();
        }
        assertThat(connect("r001_bike_app")
                        .sql("SELECT count(*) FROM pg_tables WHERE schemaname = 'r001_bike'")
                        .query(Integer.class)
                        .single())
                .isZero();

        assertThatThrownBy(() -> startService("bike", "r001_station_app").close())
                .rootCause()
                .hasMessageContaining("기본 스키마가 r001_bike이 아니라 r001_station");
    }

    private void migrate(String tenantId, String password) {
        MigrationApplication.main(new String[] {
            "--moduta.service-name=station",
            "--moduta.scope=REGION",
            "--moduta.tenant-id=" + tenantId,
            "--spring.flyway.url=" + url,
            "--spring.flyway.password=" + password
        });
    }

    private ConfigurableApplicationContext startService(String serviceName, String user) {
        return new SpringApplicationBuilder(PersistenceTestApplication.class)
                .web(WebApplicationType.NONE)
                .run(
                        "--moduta.service-name=" + serviceName,
                        "--moduta.scope=REGION",
                        "--moduta.tenant-id=001",
                        "--spring.datasource.url=" + url,
                        "--spring.datasource.username=" + user,
                        "--spring.datasource.password=local");
    }

    private JdbcClient connect(String user) {
        return JdbcClient.create(new DriverManagerDataSource(url, user, "local"));
    }
}
