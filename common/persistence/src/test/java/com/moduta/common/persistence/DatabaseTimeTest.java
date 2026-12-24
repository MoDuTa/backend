package com.moduta.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.moduta.common.testsupport.IntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.assertj.core.data.TemporalUnitOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 움직일 수 있는 시계를 넣지 않은 pod는 실제 PostgreSQL의 시각을 읽는다. */
@IntegrationTest
@SpringBootTest(
        classes = DatabaseTimeTest.SlowPod.class,
        properties = {
            "moduta.service-name=station",
            "moduta.scope=REGION",
            "moduta.tenant-id=001",
            // 트랜잭션 안에서 시각을 읽을 때 연결을 하나 더 쓰면 시간 초과로 실패한다
            "spring.datasource.hikari.maximum-pool-size=1",
            "spring.datasource.hikari.connection-timeout=2000"
        })
class DatabaseTimeTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final TemporalUnitOffset NEAR = within(1, ChronoUnit.MINUTES);

    @EnableAutoConfiguration
    static class SlowPod {

        @Bean
        Clock clock() {
            return Clock.offset(Clock.system(SEOUL), Duration.ofHours(-1));
        }
    }

    @EnableAutoConfiguration
    static class FastPod {

        @Bean
        Clock clock() {
            return Clock.offset(Clock.system(SEOUL), Duration.ofHours(1));
        }
    }

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    Clock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Value("${spring.datasource.url}")
    String url;

    @Test
    @DisplayName("설계 4.7 pod의 시계가 한 시간 빠르거나 늦어도 실제 PostgreSQL의 시각을 읽는다")
    void ignoresPodClock() {
        assertThat(clock.instant()).isBefore(readDatabase().minus(Duration.ofMinutes(50)));
        assertThat(databaseTime.now()).isCloseTo(readDatabase(), NEAR);

        try (ConfigurableApplicationContext fastPod = startFastPod()) {
            assertThat(fastPod.getBean(Clock.class).instant())
                    .isAfter(readDatabase().plus(Duration.ofMinutes(50)));
            assertThat(fastPod.getBean(DatabaseTime.class).now()).isCloseTo(readDatabase(), NEAR);
        }
    }

    @Test
    @DisplayName("설계 4.7 트랜잭션 안에서 읽어도 트랜잭션을 시작한 시각이 아니라 부른 순간의 시각이고, 연결을 더 쓰지 않는다")
    void readsCurrentTimeInsideTransaction() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Instant started = read("SELECT now()");
            // 잠금을 기다린 시간을 대신한다
            jdbc.sql("SELECT pg_sleep(0.1)").query().singleRow();

            Instant first = databaseTime.now();
            jdbc.sql("SELECT pg_sleep(0.1)").query().singleRow();
            Instant second = databaseTime.now();

            // 시험 중에 시계를 맞춰 시각이 뒤로 가도 결과가 같도록 앞뒤가 아니라 다른지만 본다
            assertThat(read("SELECT now()")).isEqualTo(started);
            assertThat(List.of(started, first, second)).doesNotHaveDuplicates();
        });
    }

    private Instant readDatabase() {
        return read("SELECT clock_timestamp()");
    }

    private Instant read(String sql) {
        return jdbc.sql(sql).query(OffsetDateTime.class).single().toInstant();
    }

    private ConfigurableApplicationContext startFastPod() {
        return new SpringApplicationBuilder(FastPod.class)
                .web(WebApplicationType.NONE)
                .run(
                        "--moduta.service-name=station",
                        "--moduta.scope=REGION",
                        "--moduta.tenant-id=001",
                        "--spring.datasource.url=" + url,
                        "--spring.datasource.password=local");
    }
}
