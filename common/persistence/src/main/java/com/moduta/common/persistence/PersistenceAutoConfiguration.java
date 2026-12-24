package com.moduta.common.persistence;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import java.time.OffsetDateTime;
import javax.sql.DataSource;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jpa.autoconfigure.EntityManagerFactoryDependsOnPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

@AutoConfiguration(
        after = {DeploymentAutoConfiguration.class, DataSourceAutoConfiguration.class},
        before = FlywayAutoConfiguration.class)
@ConditionalOnBean(DeploymentNames.class)
public class PersistenceAutoConfiguration {

    /** 구조 변경 계정을 확인한 뒤 마이그레이션을 적용하고, 실행 계정이 Flyway 이력을 고치지 못하게 한다. */
    @Bean
    FlywayMigrationStrategy schemaCheckingMigrationStrategy(DeploymentNames names) {
        return flyway -> {
            DataSource dataSource = flyway.getConfiguration().getDataSource();
            SchemaCheck.verify(dataSource, names.schema());
            String table = flyway.getConfiguration().getTable();
            try {
                flyway.migrate();
            } catch (RuntimeException failure) {
                // 앞의 파일이 적용됐으면 이력 테이블이 남는다. 거두지 못해도 원래 실패를 알린다
                try {
                    protectHistory(dataSource, table, names.databaseUser());
                } catch (RuntimeException e) {
                    failure.addSuppressed(e);
                }
                throw failure;
            }
            protectHistory(dataSource, table, names.databaseUser());
        };
    }

    /**
     * 이력 테이블도 계정 기본 권한을 받아 만들어지므로 쓰기 권한만 거둔다. Flyway의 잠금은 이미 풀렸으므로, 둘이 함께 돌아도 한쪽씩 하도록 따로 잠근다.
     */
    private static void protectHistory(DataSource dataSource, String table, String serviceAccount) {
        new JdbcTemplate(dataSource).execute("""
                DO $$ BEGIN
                    PERFORM pg_advisory_xact_lock(hashtext('%1$s'));
                    IF to_regclass('%2$s') IS NOT NULL THEN
                        REVOKE INSERT, UPDATE, DELETE ON %2$s FROM %1$s;
                    END IF;
                END $$
                """.formatted(serviceAccount, table));
    }

    /** 실행 계정은 Flyway를 돌리지 않는 업무 Pod에서도 확인한다. */
    @Bean
    @ConditionalOnBean(DataSource.class)
    InitializingBean serviceAccountSchemaCheck(DataSource dataSource, DeploymentNames names) {
        return () -> SchemaCheck.verify(dataSource, names.schema());
    }

    /** {@code now()}는 트랜잭션을 시작한 시각이라 잠금을 기다린 시간이 빠진다. */
    @Bean
    @ConditionalOnBean(DataSource.class)
    @ConditionalOnMissingBean
    DatabaseTime databaseTime(DataSource dataSource) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        return () -> jdbc.sql("SELECT clock_timestamp()")
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
    }

    @Bean
    @ConditionalOnBean(DataSource.class)
    static EntityManagerFactoryDependsOnPostProcessor checkSchemaBeforeJpa() {
        return new EntityManagerFactoryDependsOnPostProcessor("serviceAccountSchemaCheck");
    }
}
