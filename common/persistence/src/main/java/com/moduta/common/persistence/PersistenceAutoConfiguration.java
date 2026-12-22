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
            // 이력 테이블도 계정 기본 권한을 받아 만들어지므로 쓰기 권한만 거둔다. 다시 돌려도 결과가 같다
            new JdbcTemplate(dataSource)
                    .execute("REVOKE INSERT, UPDATE, DELETE ON %s FROM %s"
                            .formatted(flyway.getConfiguration().getTable(), names.databaseUser()));
        };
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
