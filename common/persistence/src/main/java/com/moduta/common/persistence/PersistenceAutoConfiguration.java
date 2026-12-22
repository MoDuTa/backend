package com.moduta.common.persistence;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = DeploymentAutoConfiguration.class, before = FlywayAutoConfiguration.class)
@ConditionalOnBean(DeploymentNames.class)
public class PersistenceAutoConfiguration {

    @Bean
    FlywayMigrationStrategy schemaCheckingMigrationStrategy(DataSource dataSource, DeploymentNames names) {
        return new SchemaCheckingMigrationStrategy(dataSource, names);
    }
}
