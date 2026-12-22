package com.moduta.common.persistence;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import javax.sql.DataSource;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jpa.autoconfigure.EntityManagerFactoryDependsOnPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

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
            flyway.migrate();
            protectHistory(dataSource, flyway.getConfiguration().getTable(), names.databaseUser());
        };
    }

    /**
     * 이력 테이블도 계정 기본 권한을 받아 만들어지므로 쓰기 권한만 거둔다. Flyway의 잠금은 이미 풀렸으므로, 둘이 함께 돌아도 한쪽씩 하도록 따로 잠근다.
     */
    private static void protectHistory(DataSource dataSource, String table, String serviceAccount) {
        new JdbcTemplate(dataSource).execute("""
                DO $$ BEGIN
                    PERFORM pg_advisory_xact_lock(hashtext('%1$s'));
                    REVOKE INSERT, UPDATE, DELETE ON %2$s FROM %1$s;
                END $$
                """.formatted(serviceAccount, table));
    }

    /** 실행 계정은 Flyway를 돌리지 않는 업무 Pod에서도 확인한다. */
    @Bean
    @ConditionalOnBean(DataSource.class)
    InitializingBean serviceAccountSchemaCheck(DataSource dataSource, DeploymentNames names) {
        return () -> SchemaCheck.verify(dataSource, names.schema());
    }

    @Bean
    @ConditionalOnBean(DataSource.class)
    static EntityManagerFactoryDependsOnPostProcessor checkSchemaBeforeJpa() {
        return new EntityManagerFactoryDependsOnPostProcessor("serviceAccountSchemaCheck");
    }
}
