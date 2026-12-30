package com.moduta.common.testsupport;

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
            PostgreSQLContainer postgres = new PostgreSQLContainer(TestImages.get("postgres"))
                    .withDatabaseName("moduta")
                    // Spring은 설정이 다른 컨텍스트를 32개까지 남겨 두고, 컨텍스트마다 연결 풀(최대 5개)이 하나씩 있다.
                    // 기본 한도 100개로는 모자라 로컬 DB(local/compose.yaml)와 같은 값으로 올린다.
                    // 명령을 바꾸면 Testcontainers가 넣던 fsync=off가 빠지므로 함께 적는다
                    .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300")
                    .withCopyFileToContainer(
                            MountableFile.forClasspathResource("init-schemas.sql"),
                            "/docker-entrypoint-initdb.d/init-schemas.sql");
            postgres.start();
            return postgres;
        }
    }
}
