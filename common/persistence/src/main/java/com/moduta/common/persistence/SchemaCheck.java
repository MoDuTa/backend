package com.moduta.common.persistence;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/** DB 계정의 기본 스키마가 이 서비스의 것인지 확인한다. 아니면 띄우지 않는다(디렉터리 설계 7.2). */
final class SchemaCheck {

    private SchemaCheck() {}

    static void verify(DataSource dataSource, String schema) {
        String current = currentSchema(dataSource);
        if (!schema.equals(current)) {
            throw new IllegalStateException(
                    "DB 계정의 기본 스키마가 %s이 아니라 %s입니다. ALTER ROLE … SET search_path를 확인하세요".formatted(schema, current));
        }
    }

    private static @Nullable String currentSchema(DataSource dataSource) {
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
