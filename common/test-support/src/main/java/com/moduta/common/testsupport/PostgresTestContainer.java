package com.moduta.common.testsupport;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * JVM 하나에 하나만 띄우는 PostgreSQL.
 *
 * <p>주소와 로컬 비밀번호만 넣는다. 계정은 배포와 같은 규칙({@code {스키마}_app}, {@code {스키마}_flyway})으로 정해지므로, 계정 기본 스키마와 다른 스키마를 읽지 못하는
 * 것까지 시험에서 함께 확인된다.
 */
public final class PostgresTestContainer {

    private PostgresTestContainer() {}

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Holder.POSTGRES.getJdbcUrl());
        registry.add("spring.datasource.password", () -> "local");
        // 환경 변수 SPRING_FLYWAY_URL이 있어도 시험이 다른 DB를 바꾸거나 비우지 않게 한다
        registry.add("spring.flyway.url", () -> Holder.POSTGRES.getJdbcUrl());
        registry.add("spring.flyway.password", () -> "local");
    }

    private static final class Holder {

        static final PostgreSQLContainer POSTGRES = start();

        private static PostgreSQLContainer start() {
            PostgreSQLContainer postgres = new PostgreSQLContainer(image())
                    .withDatabaseName("moduta")
                    .withCopyFileToContainer(
                            MountableFile.forClasspathResource("init-schemas.sql"),
                            "/docker-entrypoint-initdb.d/init-schemas.sql");
            postgres.start();
            return postgres;
        }

        private static String image() {
            Properties images = new Properties();
            try (InputStream in = PostgresTestContainer.class.getResourceAsStream("/moduta-test-images.properties")) {
                images.load(in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return images.getProperty("postgres");
        }
    }
}
