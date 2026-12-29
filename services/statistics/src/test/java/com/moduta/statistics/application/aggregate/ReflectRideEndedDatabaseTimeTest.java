package com.moduta.statistics.application.aggregate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.statistics.application.aggregate.dto.ReflectRideEndedCommand;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.concurrent.atomic.AtomicReference;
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
class ReflectRideEndedDatabaseTimeTest {

    private static final AtomicReference<Instant> DB_NOW = new AtomicReference<>(Instant.parse("2026-12-20T03:00:00Z"));

    @TestConfiguration(proxyBeanMethods = false)
    static class SkewedClockConfig {
        @Bean
        @Primary
        MovableClock podClock() {
            // Pod 시계는 만료 시각(12:10 KST)보다 뒤(12:30 KST)로 앞서 있다.
            return MovableClock.at("2026-12-20T12:30:00");
        }

        @Bean
        @Primary
        DatabaseTime skewedDatabaseTime() {
            return DB_NOW::get;
        }
    }

    @Autowired
    ReflectRideEnded reflectRideEnded;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("D-STT-16 pod 시계가 만료 시각을 넘었더라도 DB 시각(DatabaseTime) 기준 만료 전이면 재구성 보류를 유지한다")
    void judgesRebuildHoldExpiryByDatabaseTimeNotPodClock() {
        jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason, status, hold_expires_at
                )
                VALUES ('001', 'RENTAL', '2026-12-19', '2026-12-20', 'DAILY', 'REBUILDING', '2026-12-20T12:10:00+09:00')
                """).update();

        ReflectRideEndedCommand command = ReflectRideEndedCommand.builder()
                .tenantId("001")
                .rentalId("001-dbtime-check")
                .userId("user-A")
                .startedAt(Instant.parse("2026-12-19T04:00:00Z"))
                .noCharge(false)
                .correction(false)
                .build();

        // DB 시각 = 12:00 KST (만료 12:10 KST 전), Pod 시계 = 12:30 KST -> DB 시각 기준으로 보류 유지
        DB_NOW.set(OffsetDateTime.parse("2026-12-20T12:00:00+09:00").toInstant());
        assertThatThrownBy(() -> reflectRideEnded.execute(command))
                .isInstanceOf(ReconciliationInProgressException.class);
        assertThat(jdbc.sql("SELECT status FROM recon_run WHERE tenant_id = '001' AND target_date = '2026-12-19'")
                        .query(String.class)
                        .single())
                .isEqualTo("REBUILDING");

        // DB 시각 = 12:11 KST (만료 12:10 KST 경과) -> HOLD_EXPIRED 해제 및 반영
        DB_NOW.set(OffsetDateTime.parse("2026-12-20T12:11:00+09:00").toInstant());
        reflectRideEnded.execute(command);
        assertThat(jdbc.sql("SELECT fail_reason FROM recon_run WHERE tenant_id = '001' AND target_date = '2026-12-19'")
                        .query(String.class)
                        .single())
                .isEqualTo("HOLD_EXPIRED");
        assertThat(jdbc.sql("SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }
}
