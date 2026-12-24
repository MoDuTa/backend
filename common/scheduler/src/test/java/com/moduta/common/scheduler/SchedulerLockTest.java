package com.moduta.common.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.scheduler.SchedulerTestApplication.ProbeScheduler;
import com.moduta.common.testsupport.IntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@IntegrationTest
@SpringBootTest(
        classes = {SchedulerTestApplication.class, SchedulerLockTest.Meters.class},
        properties = {
            "moduta.service-name=station",
            "moduta.scope=REGION",
            "moduta.tenant-id=001",
            "moduta.idempotency.enabled=true"
        })
// @IntegrationTest가 꺼 둔 것을 켠다. @SpringBootTest의 값은 그보다 약하다
@TestPropertySource(properties = "moduta.scheduler.enabled=true")
class SchedulerLockTest {

    @TestConfiguration
    static class Meters {
        @Bean
        SimpleMeterRegistry meters() {
            return new SimpleMeterRegistry();
        }
    }

    @Autowired
    ProbeScheduler scheduler;

    @Autowired
    ExpiredRowsCleanupScheduler cleanup;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SimpleMeterRegistry meters;

    @BeforeEach
    void reset() {
        meters.clear();
        scheduler.setWork(() -> {});
    }

    private int count(String table) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return count == null ? 0 : count;
    }

    private long runs(String outcome) {
        return meters.find("moduta.scheduler.job").tags("job", "F-PRB-01", "outcome", outcome).timers().stream()
                .mapToLong(timer -> timer.count())
                .sum();
    }

    @Test
    @DisplayName("규격 10장 두 pod의 타이머가 함께 울려도 한 번만 돌고, 건너뛴 회차는 실행으로 세지 않는다")
    void runsOnce() {
        ConcurrentCalls.twice(() -> {
            scheduler.run();
            return true;
        });
        // lockAtLeastFor 안에는 늦게 울린 타이머도 건너뛴다
        scheduler.run();

        assertThat(count("done")).isEqualTo(1);
        assertThat(runs("success")).isEqualTo(1);
    }

    @RepeatedTest(2)
    @DisplayName("설계 4.7 앞 시험을 마친 뒤 시계가 뒤로 가도 다음 시험은 잠금을 얻는다")
    void releasesLockBetweenTests() {
        scheduler.run();

        assertThat(count("done")).isEqualTo(1);
        // 다음 시험에서 보면 잠근 시각이 앞날이다
        jdbc.update("UPDATE shedlock SET locked_at = locked_at + interval '1 hour'");
    }

    @Test
    @DisplayName("규격 10장 잠금 시각은 접속의 시간대와 무관한 UTC다")
    void storesUtc() {
        scheduler.run();

        assertThat(jdbc.queryForObject(
                        "SELECT abs(extract(epoch FROM timezone('UTC', now()) - locked_at)) < 60 FROM shedlock"
                                + " WHERE name = 'F-PRB-01'",
                        Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT data_type FROM information_schema.columns WHERE table_schema = current_schema()"
                                + " AND table_name = 'shedlock' AND column_name IN ('lock_until', 'locked_at')",
                        String.class))
                .containsOnly("timestamp without time zone");
    }

    @Test
    @DisplayName("설계 7.9 도는 동안 작업 이름과 새 요청 번호가 로그에 붙고, 실패도 실행 기록에 남는다")
    void recordsFailure() {
        AtomicReference<String> job = new AtomicReference<>();
        AtomicReference<String> requestId = new AtomicReference<>();
        scheduler.setWork(() -> {
            job.set(MDC.get(LogContext.JOB));
            requestId.set(MDC.get(LogContext.REQUEST_ID));
            throw new IllegalStateException("실패");
        });

        assertThatIllegalStateException().isThrownBy(() -> scheduler.run());

        assertThat(job).hasValue("F-PRB-01");
        assertThat(requestId.get()).isNotBlank();
        assertThat(MDC.get(LogContext.JOB)).isNull();
        assertThat(runs("failure")).isEqualTo(1);
    }

    @Test
    @DisplayName("규격 10장 기한이 지난 멱등 키만 나눠서 모두 지운다")
    void deletesExpiredKeys() {
        jdbc.update("""
                INSERT INTO idempotency_key (idempotency_key, api_id, actor_type, actor_id, request_hash, expires_at)
                SELECT 'k' || n, 'API-PRB-01', 'USER', 'u1', repeat('0', 64),
                       now() + CASE WHEN n <= 2500 THEN interval '-1 hour' ELSE interval '1 hour' END
                FROM generate_series(1, 2503) n
                """);

        cleanup.run();

        assertThat(count("idempotency_key")).isEqualTo(3);
    }
}
