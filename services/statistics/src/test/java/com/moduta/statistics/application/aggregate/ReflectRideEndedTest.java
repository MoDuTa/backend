package com.moduta.statistics.application.aggregate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.statistics.application.aggregate.dto.ReflectRideEndedCommand;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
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
class ReflectRideEndedTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        @Primary
        MovableClock testClock() {
            return MovableClock.at("2026-12-20T12:00:00");
        }
    }

    @Autowired
    MovableClock clock;

    @Autowired
    ReflectRideEnded reflectRideEnded;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void resetClock() {
        clock.moveTo(OffsetDateTime.parse("2026-12-20T12:00:00+09:00").toZonedDateTime());
    }

    @Test
    @DisplayName("F-STT-03 기본 흐름: 대여 시작 날짜(KST)로 집계하고 동일 이용자 다회 이용은 실이용자 1명으로 센다")
    void aggregatesByKstStartDateAndDeduplicatesDailyUsers() {
        // UTC 2026-12-18T16:30:00Z == KST 2026-12-19T01:30:00+09:00
        reflectRideEnded.execute(cmd("001", "001-r1", "user-A", Instant.parse("2026-12-18T16:30:00Z"), false, false));
        reflectRideEnded.execute(cmd("001", "001-r2", "user-A", Instant.parse("2026-12-19T05:00:00Z"), false, false));
        reflectRideEnded.execute(cmd("001", "001-r3", "user-B", Instant.parse("2026-12-19T06:00:00Z"), false, false));

        Integer rentalCount = jdbc.sql(
                        "SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                .query(Integer.class)
                .single();
        Integer uniqueUsers = jdbc.sql(
                        "SELECT unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                .query(Integer.class)
                .single();

        assertThat(rentalCount).isEqualTo(3);
        assertThat(uniqueUsers).isEqualTo(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM daily_user WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-STT-03, R-STT-03 요금 없이 종료(isNoCharge)와 정정(isCorrection) 대여를 집계에서 제외한다")
    void excludesNoChargeAndCorrectionRentals() {
        reflectRideEnded.execute(
                cmd("001", "001-nocharge", "user-A", Instant.parse("2026-12-19T02:00:00Z"), true, false));
        reflectRideEnded.execute(cmd("001", "001-corr", "user-B", Instant.parse("2026-12-19T03:00:00Z"), false, true));

        assertThat(jdbc.sql("SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT is_counted FROM reflected_rental WHERE rental_id = '001-nocharge'")
                        .query(Boolean.class)
                        .single())
                .isFalse();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM reflected_rental WHERE rental_id = '001-corr'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM daily_user")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-STT-03 E1 동일 대여 종료를 10회 중복 수신해도 1회만 집계한다")
    void ignoresDuplicateRideEndedEvents() {
        ReflectRideEndedCommand command =
                cmd("001", "001-dup", "user-A", Instant.parse("2026-12-19T04:00:00Z"), false, false);
        for (int i = 0; i < 10; i++) {
            reflectRideEnded.execute(command);
        }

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
    @DisplayName("F-STT-03 E3, D-STT-17 90일 보관 기간보다 오래된 날짜의 이벤트는 더하지 않고 recon_pending(LATE_EVENT)에 남긴다")
    void enqueuesLateEventOlderThanRetentionWindow() {
        // todayKst = 2026-12-20 -> 90일 전 = 2026-09-21 -> 2026-09-20은 보관 기간 밖
        reflectRideEnded.execute(cmd("001", "001-old", "user-A", Instant.parse("2026-09-20T03:00:00Z"), false, false));

        assertThat(jdbc.sql("SELECT COUNT(*) FROM usage_daily")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM reflected_rental")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("""
                SELECT pending_reason
                  FROM recon_pending
                 WHERE tenant_id = '001' AND recon_kind = 'RENTAL' AND target_date = '2026-09-20'
                """).query(String.class).single()).isEqualTo("LATE_EVENT");
    }

    @Test
    @DisplayName("F-STT-03 E3, D-STT-16 재구성 중(REBUILDING) 만료 전 이벤트는 보류 예외를 던져 롤백하고, 만료 후에는 HOLD_EXPIRED로 풀고 반영한다")
    void defersWhileRebuildingAndReleasesAfterHoldExpiry() {
        jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason, status, hold_expires_at
                )
                VALUES ('001', 'RENTAL', '2026-12-19', '2026-12-20', 'DAILY', 'REBUILDING', '2026-12-20T12:10:00+09:00')
                """).update();

        ReflectRideEndedCommand command =
                cmd("001", "001-during-recon", "user-A", Instant.parse("2026-12-19T04:00:00Z"), false, false);

        // 만료 전(12:00 <= 12:10): 재시도 예외 발생 및 반영 롤백
        assertThatThrownBy(() -> reflectRideEnded.execute(command))
                .isInstanceOf(ReconciliationInProgressException.class);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM reflected_rental")
                        .query(Integer.class)
                        .single())
                .isZero();

        // 만료 후(12:11 > 12:10): HOLD_EXPIRED로 풀고 recon_pending에 남긴 뒤 이벤트 반영
        clock.moveTo(OffsetDateTime.parse("2026-12-20T12:11:00+09:00").toZonedDateTime());
        reflectRideEnded.execute(command);

        assertThat(jdbc.sql("SELECT status FROM recon_run WHERE tenant_id = '001' AND target_date = '2026-12-19'")
                        .query(String.class)
                        .single())
                .isEqualTo("FAILED");
        assertThat(jdbc.sql("SELECT fail_reason FROM recon_run WHERE tenant_id = '001' AND target_date = '2026-12-19'")
                        .query(String.class)
                        .single())
                .isEqualTo("HOLD_EXPIRED");
        assertThat(jdbc.sql("""
                SELECT pending_reason FROM recon_pending
                 WHERE tenant_id = '001' AND recon_kind = 'RENTAL' AND target_date = '2026-12-19'
                """).query(String.class).single()).isEqualTo("LATE_EVENT");
        assertThat(jdbc.sql("SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-STT-03 E3, NF-STT-02 일일 대조(RECON)로 이미 반영된 대여의 지연 이벤트는 무시하고 같은 날 신규 건만 반영한다")
    void ignoresDelayedEventAlreadyReflectedByReconciliationAndReflectsOnlyNewOnes() {
        jdbc.sql("""
                INSERT INTO usage_daily (tenant_id, use_date, rental_count, unique_users)
                VALUES ('001', '2026-12-19', 1, 1)
                """).update();
        jdbc.sql("""
                INSERT INTO reflected_rental (rental_id, tenant_id, start_date, is_counted, reflect_source)
                VALUES ('001-recon-counted', '001', '2026-12-19', true, 'RECON'),
                       ('001-recon-excluded', '001', '2026-12-19', false, 'RECON')
                """).update();

        // 일일 대조 선반영 건(유효·제외 모두) 지연 최초 도착 -> 무시
        reflectRideEnded.execute(
                cmd("001", "001-recon-counted", "user-A", Instant.parse("2026-12-19T02:00:00Z"), false, false));
        reflectRideEnded.execute(
                cmd("001", "001-recon-excluded", "user-B", Instant.parse("2026-12-19T03:00:00Z"), false, false));
        // 같은 날 새로 생긴 건만 반영
        reflectRideEnded.execute(
                cmd("001", "001-new-after-recon", "user-C", Instant.parse("2026-12-19T04:00:00Z"), false, false));

        assertThat(jdbc.sql("SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql("SELECT unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM daily_user WHERE tenant_id = '001' AND use_date = '2026-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    private static ReflectRideEndedCommand cmd(
            String tenantId, String rentalId, String userId, Instant startedAt, boolean noCharge, boolean correction) {
        return ReflectRideEndedCommand.builder()
                .tenantId(tenantId)
                .rentalId(rentalId)
                .userId(userId)
                .startedAt(startedAt)
                .noCharge(noCharge)
                .correction(correction)
                .build();
    }
}
