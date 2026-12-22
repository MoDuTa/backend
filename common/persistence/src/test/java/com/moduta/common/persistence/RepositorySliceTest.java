package com.moduta.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.testsupport.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 저장소 시험(디렉터리 설계 4.7)이 쓰는 모양 그대로 */
@IntegrationTest
@DataJpaTest(properties = {"moduta.service-name=station", "moduta.scope=REGION", "moduta.tenant-id=001"})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RepositorySliceTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DeploymentNames names;

    @Autowired
    FlywayMigrationStrategy migrationStrategy;

    @RepeatedTest(2)
    @DisplayName("설계 4.7 저장소 시험도 자기 스키마에서 돌고, 커밋한 줄은 시험이 끝나면 비워진다")
    void cleansCommittedRows() {
        assertThat(migrationStrategy).isInstanceOf(SchemaCheckingMigrationStrategy.class);
        assertThat(jdbc.sql("SELECT current_schema()").query(String.class).single())
                .isEqualTo(names.schema());
        assertThat(jdbc.sql("SELECT count(*) FROM probe").query(Integer.class).single())
                .isZero();

        jdbc.sql("INSERT INTO probe VALUES ('남으면 안 됨')").update();
    }

    @RepeatedTest(2)
    @DisplayName("설계 4.7 Flyway가 넣은 기본 행은 시험이 바꿔도 처음 값으로 돌아온다")
    void restoresSeedRows() {
        assertThat(jdbc.sql("SELECT last_issued FROM probe_counter")
                        .query(Integer.class)
                        .single())
                .isZero();

        jdbc.sql("UPDATE probe_counter SET last_issued = 1").update();
    }
}

/** 첫 시험이 {@code @Sql}을 쓰는 경우를 보려고 클래스를 따로 둔다. */
@IntegrationTest
@DataJpaTest(properties = {"moduta.service-name=station", "moduta.scope=REGION", "moduta.tenant-id=001"})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SqlScriptSliceTest {

    @Autowired
    JdbcClient jdbc;

    @RepeatedTest(2)
    @Sql(statements = "INSERT INTO probe VALUES ('@Sql 자료')")
    @DisplayName("설계 4.7 시험 메서드의 @Sql 자료는 기본 행으로 기억하지 않는다")
    void forgetsSqlScriptRows() {
        assertThat(jdbc.sql("SELECT count(*) FROM probe").query(Integer.class).single())
                .isEqualTo(1);
    }
}
