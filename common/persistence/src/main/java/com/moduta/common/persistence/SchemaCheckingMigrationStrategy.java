package com.moduta.common.persistence;

import com.moduta.common.core.deployment.DeploymentNames;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;

/** DB 계정의 기본 스키마가 이 서비스의 것일 때만 마이그레이션을 적용한다. 아니면 서비스를 띄우지 않는다. */
final class SchemaCheckingMigrationStrategy implements FlywayMigrationStrategy {

    private final DataSource dataSource;
    private final DeploymentNames names;

    SchemaCheckingMigrationStrategy(DataSource dataSource, DeploymentNames names) {
        this.dataSource = dataSource;
        this.names = names;
    }

    @Override
    public void migrate(Flyway flyway) {
        String current = currentSchema();
        if (!names.schema().equals(current)) {
            throw new IllegalStateException("DB 계정의 기본 스키마가 %s이 아니라 %s입니다. ALTER ROLE … SET search_path를 확인하세요"
                    .formatted(names.schema(), current));
        }
        flyway.migrate();
    }

    private @Nullable String currentSchema() {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT current_schema()")) {
            result.next();
            return result.getString(1);
        } catch (SQLException e) {
            throw new IllegalStateException("DB 계정의 기본 스키마를 확인하지 못했습니다", e);
        }
    }
}
