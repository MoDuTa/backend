package com.moduta.common.persistence.testing;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.jdbc.SqlScriptsTestExecutionListener;
import org.springframework.test.context.support.AbstractTestExecutionListener;

/**
 * DB를 쓰는 시험이 하나 끝날 때마다 자기 스키마의 테이블을 모두 비우고, Flyway가 넣은 기본 행만 되돌린다. Flyway 이력은 남긴다(디렉터리 설계 4.7).
 *
 * <p>이 픽스처가 있으면 저절로 돈다. 시험 메서드에 {@code @Transactional}을 붙이지 않는다. {@code @BeforeAll}이나 {@code BEFORE_TEST_CLASS} 단계의 {@code @Sql}로 넣은 행은 기본 행으로 잘못
 * 기억하므로 자료는 {@code @BeforeEach}나 시험 안에서 넣는다.
 */
public final class SchemaCleaner extends AbstractTestExecutionListener {

    private static final String SEEDS = SchemaCleaner.class.getName() + ".seeds";

    /** 메서드의 {@code @Sql}보다 먼저 기본 행을 읽고, 그 정리 스크립트보다 나중에 비운다. */
    @Override
    public int getOrder() {
        return SqlScriptsTestExecutionListener.ORDER - 1;
    }

    @Override
    public void beforeTestMethod(TestContext testContext) {
        if (!testContext.hasAttribute(SEEDS)) {
            withDatabase(testContext, jdbc -> testContext.setAttribute(SEEDS, readSeeds(jdbc)));
        }
    }

    @Override
    public void afterTestMethod(TestContext testContext) {
        withDatabase(testContext, jdbc -> {
            List<String> tables = tables(jdbc);
            if (!tables.isEmpty()) {
                jdbc.sql("TRUNCATE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE")
                        .update();
            }
            // ShedLock은 한 번 만든 행이 있다고 기억하므로 지우지 않고 잠금만 푼다. 잠근 시각으로 풀면 시계가 뒤로 갔을 때 다음 시험이 잠금을 얻지 못한다
            jdbc.sql("UPDATE shedlock SET lock_until = 'epoch'").update();
            if (testContext.getAttribute(SEEDS) instanceof Map<?, ?> seeds) {
                seeds.forEach((table, rows) -> jdbc.sql(
                                "INSERT INTO %1$s SELECT * FROM json_populate_recordset(NULL::%1$s, ?::json)"
                                        .formatted(table))
                        .param(rows)
                        .update());
            }
        });
    }

    private static void withDatabase(TestContext testContext, Consumer<JdbcClient> work) {
        if (testContext.hasApplicationContext()) {
            testContext
                    .getApplicationContext()
                    // 번호 되돌리기는 소유자만 할 수 있어 구조 변경 계정으로 비운다
                    .getBeanProvider(Flyway.class)
                    .ifUnique(flyway -> work.accept(
                            JdbcClient.create(flyway.getConfiguration().getDataSource())));
        }
    }

    /** 행이 있는 테이블과 그 행들의 JSON */
    private static Map<String, String> readSeeds(JdbcClient jdbc) {
        Map<String, String> seeds = new TreeMap<>();
        for (String table : tables(jdbc)) {
            jdbc.sql("SELECT json_agg(t)::text FROM " + table + " t HAVING count(*) > 0")
                    .query(String.class)
                    .optional()
                    .ifPresent(rows -> seeds.put(table, rows));
        }
        return seeds;
    }

    private static List<String> tables(JdbcClient jdbc) {
        return jdbc.sql("""
                        SELECT quote_ident(tablename) FROM pg_tables
                        WHERE schemaname = current_schema()
                          AND tablename NOT IN ('flyway_schema_history', 'shedlock')
                        """).query(String.class).list();
    }
}
