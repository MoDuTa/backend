package com.moduta.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
    @DisplayName("규격 5장 마이그레이션이 중간에 실패해도 실행 계정은 이력을 바꾸지 못하고, 처음 실패 원인이 남는다")
    void historyIsProtectedAfterFailure(@TempDir Path files) throws IOException {
        Files.writeString(files.resolve("V1__init.sql"), "CREATE TABLE applied (id int)");
        Files.writeString(files.resolve("V202612010000__fail.sql"), "SELECT 1 / 0");

        assertThatThrownBy(() -> migrate("report", "001", "local", "--spring.flyway.locations=filesystem:" + files))
                .rootCause()
                .hasMessageContaining("division by zero");

        JdbcClient report = connect("r001_report_app");
        assertThat(report.sql("SELECT count(*) FROM flyway_schema_history")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThatThrownBy(() -> report.sql("DELETE FROM flyway_schema_history").update())
                .rootCause()
                .hasMessageContaining("permission denied for table flyway_schema_history");
    }

    @Test
    @DisplayName("규격 5장 이력 테이블이 만들어지기 전에 실패해도 처음 실패 원인이 남는다")
    void failureBeforeHistoryIsKept(@TempDir Path files) throws IOException {
        Files.writeString(files.resolve("V1__first.sql"), "SELECT 1");
        Files.writeString(files.resolve("V1__second.sql"), "SELECT 1");

        assertThatThrownBy(() -> migrate("report", "002", "local", "--spring.flyway.locations=filesystem:" + files))
                .rootCause()
                .hasMessageContaining("more than one migration with version 1")
                .hasNoSuppressedExceptions();
    }

    @Test
    @DisplayName("설계 4.4 Flyway 전용 실행에 접속 주소가 없으면 종료 코드가 0이 아니다")
    void migrationOnlyRunWithoutUrl() throws IOException, InterruptedException {
        // 개발자 컴퓨터에 SPRING_FLYWAY_URL이 있어도 주소가 없는 경우를 시험하도록 환경 변수를 지운 프로세스에서 돌린다.
        // 그래도 다른 DB에 붙는 일이 없게 틀린 비밀번호를 넣는다
        ProcessBuilder job = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        MigrationApplication.class.getName(),
                        "--moduta.service-name=station",
                        "--moduta.scope=REGION",
                        "--moduta.tenant-id=002",
                        "--spring.flyway.password=wrong-password")
                .redirectErrorStream(true);
        job.environment().keySet().removeIf(name -> name.startsWith("SPRING_") || name.startsWith("MODUTA_"));

        Process process = job.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).as(output).isNotZero();
        assertThat(output).contains("IllegalStateException", "SPRING_FLYWAY_URL");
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
        migrate("station", tenantId, password, "--spring.flyway.locations=classpath:db/common,classpath:db/migration");
    }

    private void migrate(String serviceName, String tenantId, String password, String locations) {
        MigrationApplication.main(new String[] {
            locations,
            "--moduta.service-name=" + serviceName,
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
