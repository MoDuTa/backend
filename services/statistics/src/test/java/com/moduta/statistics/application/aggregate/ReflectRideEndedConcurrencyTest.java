package com.moduta.statistics.application.aggregate;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.statistics.application.aggregate.dto.ReflectRideEndedCommand;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
@SpringBootTest
class ReflectRideEndedConcurrencyTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        @Primary
        MovableClock testClock() {
            return MovableClock.at("2026-12-20T12:00:00");
        }
    }

    @Autowired
    ReflectRideEnded reflectRideEnded;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("NF-STT-02, D-STT-15 두 pod가 같은 대여 종료 이벤트를 동시에 처리해도 1건·1명만 반영된다")
    void concurrentDuplicateRentalReflectsOnce() {
        ReflectRideEndedCommand command = ReflectRideEndedCommand.builder()
                .tenantId("001")
                .rentalId("001-concurrent-dup")
                .userId("user-A")
                .startedAt(Instant.parse("2026-12-19T05:00:00Z"))
                .noCharge(false)
                .correction(false)
                .build();

        List<Outcome<Void>> outcomes = ConcurrentCalls.twice(() -> {
            reflectRideEnded.execute(command);
            return null;
        });

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(jdbc.sql("SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("SELECT unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("D-STT-15 두 pod가 같은 날짜의 서로 다른 대여(동일 이용자)를 동시에 처리해도 건수 2·실이용자 1로 일치한다")
    void concurrentDifferentRentalsSameUserCountsAccurately() {
        ReflectRideEndedCommand first = ReflectRideEndedCommand.builder()
                .tenantId("001")
                .rentalId("001-concurrent-1")
                .userId("user-same")
                .startedAt(Instant.parse("2026-12-19T05:00:00Z"))
                .noCharge(false)
                .correction(false)
                .build();
        ReflectRideEndedCommand second = ReflectRideEndedCommand.builder()
                .tenantId("001")
                .rentalId("001-concurrent-2")
                .userId("user-same")
                .startedAt(Instant.parse("2026-12-19T06:00:00Z"))
                .noCharge(false)
                .correction(false)
                .build();

        List<Outcome<Void>> outcomes = ConcurrentCalls.together(
                () -> {
                    reflectRideEnded.execute(first);
                    return null;
                },
                () -> {
                    reflectRideEnded.execute(second);
                    return null;
                });

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(jdbc.sql("SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql("SELECT unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }
}
