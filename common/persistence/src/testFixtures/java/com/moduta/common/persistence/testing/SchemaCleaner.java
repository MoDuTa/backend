package com.moduta.common.persistence.testing;

import java.util.List;
import javax.sql.DataSource;
import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

/**
 * DB를 쓰는 시험이 하나 끝날 때마다 자기 스키마의 테이블을 모두 비운다. Flyway 이력은 남긴다(디렉터리 설계 4.7).
 *
 * <p>이 픽스처가 있으면 저절로 돈다. 시험 메서드에 {@code @Transactional}을 붙이지 않는다.
 */
public final class SchemaCleaner extends AbstractTestExecutionListener {

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void afterTestMethod(TestContext testContext) {
        if (!testContext.hasApplicationContext()) {
            return;
        }
        ApplicationContext context = testContext.getApplicationContext();
        context.getBeanProvider(DataSource.class).ifUnique(SchemaCleaner::clean);
    }

    private static void clean(DataSource dataSource) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        List<String> tables = jdbc.sql("""
                        SELECT quote_ident(tablename) FROM pg_tables
                        WHERE schemaname = current_schema() AND tablename <> 'flyway_schema_history'
                        """).query(String.class).list();
        if (!tables.isEmpty()) {
            jdbc.sql("TRUNCATE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE")
                    .update();
        }
    }
}
