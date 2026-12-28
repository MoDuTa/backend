package com.moduta.statistics;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
@SpringBootTest
class StatisticsApplicationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("자기 스키마에 테이블을 만들고 뜬다")
    void startsOnOwnSchema() {
        List<String> tables = jdbc.sql("SELECT tablename FROM pg_tables WHERE schemaname = 'central_statistics'")
                .query(String.class)
                .list();

        assertThat(tables)
                .contains("flyway_schema_history", "shedlock", "usage_daily")
                .doesNotContain("relocation_daily", "reflected_visit", "relocation_standard");
    }
}
