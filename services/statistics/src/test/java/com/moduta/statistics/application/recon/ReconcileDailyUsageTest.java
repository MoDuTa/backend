package com.moduta.statistics.application.recon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.statistics.application.aggregate.ReconciliationInProgressException;
import com.moduta.statistics.application.aggregate.ReflectRideEnded;
import com.moduta.statistics.application.aggregate.dto.ReflectRideEndedCommand;
import com.moduta.statistics.application.port.RegionalRentalPort;
import com.moduta.statistics.application.port.RegionalRentalPort.DailyRentalCountsPage;
import com.moduta.statistics.application.port.RegionalRentalPort.DailyRentalItem;
import com.moduta.statistics.application.port.RegionalRentalPort.DailyRentalsPage;
import com.moduta.statistics.application.port.RegionalRentalPort.FetchResult;
import com.moduta.statistics.application.port.RegionalRentalPort.UnusedFixItem;
import com.moduta.statistics.application.port.RegionalRentalPort.UnusedFixesPage;
import com.moduta.statistics.application.port.TenantHistoryPort;
import com.moduta.statistics.application.port.TenantHistoryPort.TenantHistoryItem;
import com.moduta.statistics.application.port.TenantHistoryPort.TenantHistoryPage;
import com.moduta.statistics.application.port.TenantSyncPort;
import com.moduta.statistics.application.port.TenantSyncPort.TenantInfoItem;
import com.moduta.statistics.application.port.TenantSyncPort.TenantReservation;
import com.moduta.statistics.application.port.TenantSyncPort.TenantStatusSnapshot;
import com.moduta.statistics.application.recon.dto.ReconScopeResult;
import com.moduta.statistics.domain.StatisticsErrorCode;
import com.moduta.statistics.domain.usage.AnonKeyHasher;
import com.moduta.statistics.infra.scheduler.DailyReconcileScheduler;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@IntegrationTest
@SpringBootTest
class ReconcileDailyUsageTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        @Primary
        MovableClock testClock() {
            return MovableClock.at("2026-12-19T02:00:00");
        }
    }

    @Autowired
    MovableClock clock;

    @Autowired
    ReconcileDailyUsage reconcileDailyUsage;

    @Autowired
    GetReconScope getReconScope;

    @Autowired
    ReflectRideEnded reflectRideEnded;

    @Autowired
    AnonKeyHasher anonKeyHasher;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    TenantSyncPort tenantSyncPort;

    @MockitoBean
    TenantHistoryPort tenantHistoryPort;

    @MockitoBean
    RegionalRentalPort regionalRentalPort;

    @BeforeEach
    void setUp() {
        clock.moveTo(OffsetDateTime.parse("2026-12-19T02:00:00+09:00").toZonedDateTime());
        reset(tenantSyncPort, tenantHistoryPort, regionalRentalPort);
        when(tenantSyncPort.fetchTenantInfoList()).thenReturn(Optional.empty());
        when(tenantSyncPort.fetchTenantStatus(anyString())).thenReturn(Optional.empty());
        when(tenantHistoryPort.fetchStatusHistories(anyString(), anyLong())).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("F-STT-04 지자체 사본 대조: API-TNT-30·29·31로 이름·현재 상태·예정·누락 활성 기간 이력을 복구한다")
    void reconcilesTenantCopiesAndMissingActiveHistory() {
        when(tenantSyncPort.fetchTenantInfoList())
                .thenReturn(Optional.of(List.of(new TenantInfoItem("001", "서울특별시", 2L))));
        when(tenantSyncPort.fetchTenantStatus("001"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        "001",
                        TenantStatus.ACTIVE,
                        3L,
                        Instant.parse("2026-12-01T00:00:00Z"),
                        4L,
                        new TenantReservation(4L, TenantStatus.PAUSED, Instant.parse("2026-12-25T00:00:00Z")))));
        when(tenantHistoryPort.fetchStatusHistories("001", 0L))
                .thenReturn(Optional.of(new TenantHistoryPage(
                        List.of(
                                new TenantHistoryItem(
                                        1L, null, TenantStatus.REGISTERED, Instant.parse("2026-11-29T00:00:00Z")),
                                new TenantHistoryItem(
                                        2L, 1L, TenantStatus.READY, Instant.parse("2026-11-30T00:00:00Z")),
                                new TenantHistoryItem(
                                        3L, 2L, TenantStatus.ACTIVE, Instant.parse("2026-12-01T00:00:00Z"))),
                        true,
                        null)));
        stubEmptyRentalResponses("001", false, null);

        reconcileDailyUsage.execute();

        var snap = jdbc.sql("""
                SELECT tenant_name, info_change_no, current_status, applied_no, latest_change_no,
                       reservation_no, scheduled_status, history_confirmed_no, is_listed, first_active_date
                  FROM tenant_snapshot
                 WHERE tenant_id = '001'
                """).query().singleRow();
        assertThat(snap.get("tenant_name")).isEqualTo("서울특별시");
        assertThat(snap.get("current_status")).isEqualTo("ACTIVE");
        assertThat(snap.get("applied_no")).isEqualTo(3L);
        assertThat(snap.get("reservation_no")).isEqualTo(4L);
        assertThat(snap.get("scheduled_status")).isEqualTo("PAUSED");
        assertThat(snap.get("history_confirmed_no")).isEqualTo(3L);
        assertThat(snap.get("is_listed")).isEqualTo(true);
        assertThat(snap.get("first_active_date")).isEqualTo(Date.valueOf("2026-12-01"));

        Integer openPeriods = jdbc.sql(
                        "SELECT COUNT(*) FROM tenant_active_period WHERE tenant_id = '001' AND end_date IS NULL")
                .query(Integer.class)
                .single();
        assertThat(openPeriods).isEqualTo(1);
    }

    @Test
    @DisplayName("F-STT-04 기본·R-STT-06: 사후 미이용 정정과 누락 건을 전량 목록으로 재구성하고 지연 EV-RNT-03 이중 집계를 차단한다")
    void rebuildsMismatchAndUnusedCorrectionPreservingUniqueUsersAndBlockingLateDuplicate() {
        insertActiveTenant("001", TenantStatus.ACTIVE);

        // 2026-12-18: U1이 2회 이용(r1, r2) -> 사전 집계 2건/1명. 이후 r1이 사후 미이용 정정되고 누락된 U2(r3)가 존재하지 않는 시나리오
        ride("001", "001-r1", "U1", "2026-12-18T01:00:00Z");
        ride("001", "001-r2", "U1", "2026-12-18T03:00:00Z");

        // 14일 밖 날짜(2026-11-10): 정정 재전송 목록에서 발견되어 강제 재구성
        LocalDate oldDate = LocalDate.of(2026, 11, 10);
        LocalDate targetDate = LocalDate.of(2026, 12, 18);

        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("CORRECTED"), eq(targetDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        1,
                        false,
                        null,
                        List.of(new DailyRentalItem(
                                "001-old1", "U9", Instant.parse("2026-11-10T01:00:00Z"), false, true)),
                        null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("001"), eq(targetDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage(
                        "001", 1, false, null, List.of(new UnusedFixItem("001-r1", targetDate)), null)));

        // API-RNT-40 건수: 12-18은 1건, 11-10은 1건, 나머지 0건
        when(regionalRentalPort.fetchDailyRentalCounts(eq("001"), any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(1);
            LocalDate to = inv.getArgument(2);
            Map<LocalDate, Integer> map = new java.util.HashMap<>();
            if (!oldDate.isBefore(from) && !oldDate.isAfter(to)) {
                map.put(oldDate, 1);
            }
            if (!targetDate.isBefore(from) && !targetDate.isAfter(to)) {
                map.put(targetDate, 1);
            }
            return FetchResult.ok(new DailyRentalCountsPage("001", map, false, null));
        });

        // API-RNT-41 RECOUNT: 12-18은 r1(isNoCharge=true), r2(U1, valid), r3(U2, 지연 누락건) -> 유효 2건/2명
        // (r1이 미이용 정정되고, r3가 누락 이벤트였던 복합 케이스)
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("RECOUNT"), eq(targetDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        3,
                        false,
                        null,
                        List.of(
                                new DailyRentalItem("001-r1", "U1", Instant.parse("2026-12-18T01:00:00Z"), true, false),
                                new DailyRentalItem(
                                        "001-r2", "U1", Instant.parse("2026-12-18T03:00:00Z"), false, false),
                                new DailyRentalItem(
                                        "001-r3", "U2", Instant.parse("2026-12-18T04:00:00Z"), false, false)),
                        null)));
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("RECOUNT"), eq(oldDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        1,
                        false,
                        null,
                        List.of(new DailyRentalItem(
                                "001-old1", "U9", Instant.parse("2026-11-10T01:00:00Z"), false, false)),
                        null)));

        int responded = reconcileDailyUsage.execute();
        assertThat(responded).isEqualTo(1);

        // 12-18: r1 제외, r2+r3 유효 -> 2건/2명
        var dec18 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query()
                .singleRow();
        assertThat(dec18.get("rental_count")).isEqualTo(2);
        assertThat(dec18.get("unique_users")).isEqualTo(2);

        // 11-10 (14일 밖 정정 재전송 원래 시작일): 1건/1명 재구성 완료
        var nov10 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-11-10'")
                .query()
                .singleRow();
        assertThat(nov10.get("rental_count")).isEqualTo(1);
        assertThat(nov10.get("unique_users")).isEqualTo(1);

        // 대조로 이미 반영된 r3의 지연 EV-RNT-03 도착 -> pk_reflected_rental로 이중 집계 차단
        ride("001", "001-r3", "U2", "2026-12-18T04:00:00Z");
        Integer countAfterLate = jdbc.sql(
                        "SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query(Integer.class)
                .single();
        assertThat(countAfterLate).isEqualTo(2);
    }

    @Test
    @DisplayName("F-STT-04 E1·E2: 일부 지자체 무응답을 격리하고, 부분 목록 수신(PARTIAL_LIST) 시 기존 집계를 덮어쓰지 않는다")
    void isolatesUnavailableTenantAndProtectsExistingAggregateOnPartialList() {
        insertActiveTenant("001", TenantStatus.ACTIVE);
        insertActiveTenant("002", TenantStatus.ACTIVE);

        // 001은 12-18 기존 집계 1건/1명
        ride("001", "001-r1", "U1", "2026-12-18T01:00:00Z");

        // 001: 정정 목록 빈 응답, 건수 조회는 12-18에 3건(차이 발생), RECOUNT 1페이지 성공 후 2페이지 503(PARTIAL_LIST)
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("001"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("001"), any(), any()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalCountsPage("001", Map.of(LocalDate.of(2026, 12, 18), 3), false, null)));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("001"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        3,
                        false,
                        null,
                        List.of(new DailyRentalItem(
                                "001-r1", "U1", Instant.parse("2026-12-18T01:00:00Z"), false, false)),
                        "cursor-2")));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("001"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 18)), eq("cursor-2"), anyInt()))
                .thenReturn(FetchResult.unavailable());

        // 002: 완전 무응답(503) -> 001 처리에 영향 주지 않음
        when(regionalRentalPort.fetchDailyRentals(eq("002"), anyString(), any(), any(), anyInt()))
                .thenReturn(FetchResult.unavailable());

        reconcileDailyUsage.execute();

        // 001의 기존 집계 1건/1명 유지, recon_run은 FAILED(PARTIAL_LIST), recon_pending 등록
        var dec18 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query()
                .singleRow();
        assertThat(dec18.get("rental_count")).isEqualTo(1);
        assertThat(dec18.get("unique_users")).isEqualTo(1);

        String failReason = jdbc.sql("""
                SELECT fail_reason FROM recon_run
                 WHERE tenant_id = '001' AND recon_kind = 'RENTAL' AND target_date = '2026-12-18'
                """).query(String.class).single();
        assertThat(failReason).isEqualTo("PARTIAL_LIST");

        Integer pendingCount001 = jdbc.sql("""
                SELECT COUNT(*) FROM recon_pending
                 WHERE tenant_id = '001' AND recon_kind = 'RENTAL' AND target_date = '2026-12-18'
                """).query(Integer.class).single();
        assertThat(pendingCount001).isEqualTo(1);

        // 002는 fail_streak 1 증가
        Integer streak002 = jdbc.sql(
                        "SELECT fail_streak FROM recon_scope WHERE tenant_id = '002' AND source_service = 'RENTAL'")
                .query(Integer.class)
                .single();
        assertThat(streak002).isEqualTo(1);
    }

    @Test
    @DisplayName("F-STT-04 E3·API-STT-03: 대조 마감 표시 수신 시 COMPLETED로 전환하고 ENDED 7일 연속 무응답은 NO_RESPONSE로 제외한다")
    void completesClosedScopeAndExcludesEndedTenantAfterSevenDayNoResponse() {
        insertActiveTenant("001", TenantStatus.ENDED);
        insertActiveTenant("002", TenantStatus.ENDED);

        // 001: 마감 날짜 2026-12-18 응답 -> 대조 완료 후 COMPLETED
        stubEmptyRentalResponses("001", true, LocalDate.of(2026, 12, 18));

        // 002: 7일 연속 무응답 시뮬레이션 (이미 6일 실패 상태 + 오늘 7일째 무응답)
        jdbc.sql("""
                INSERT INTO recon_scope (tenant_id, source_service, scope_status, fail_streak, last_batch_date)
                VALUES ('002', 'RENTAL', 'ACTIVE', 6, '2026-12-18')
                """).update();
        jdbc.sql("""
                INSERT INTO recon_pending (tenant_id, recon_kind, target_date, pending_reason)
                VALUES ('002', 'RENTAL', '2026-12-10', 'RETRY')
                """).update();
        when(regionalRentalPort.fetchDailyRentals(eq("002"), anyString(), any(), any(), anyInt()))
                .thenReturn(FetchResult.unavailable());

        reconcileDailyUsage.execute();

        ReconScopeResult res001 = getReconScope.execute("001");
        assertThat(res001.isAllCompleted()).isTrue();
        assertThat(res001.getSources()).hasSize(1);
        assertThat(res001.getSources().get(0).getScopeStatus()).isEqualTo("COMPLETED");
        assertThat(res001.getSources().get(0).getClosingDate()).isEqualTo(LocalDate.of(2026, 12, 18));
        assertThat(res001.getSources().get(0).getPendingCount()).isZero();
        assertThat(res001.getSources().get(0).getClosedAt()).isNotNull();

        ReconScopeResult res002 = getReconScope.execute("002");
        assertThat(res002.isAllCompleted()).isFalse();
        assertThat(res002.getSources()).hasSize(1);
        assertThat(res002.getSources().get(0).getScopeStatus()).isEqualTo("NO_RESPONSE");
        assertThat(res002.getSources().get(0).getPendingCount()).isZero();
        assertThat(res002.getSources().get(0).getClosedAt()).isNotNull();
    }

    @Test
    @DisplayName("F-STT-04 D-STT-17: 배치 끝에 24개월 익명 키, 90일 반영 완료 대여, 1년 대조 이력을 파기하고 REBUILDING 행은 보호한다")
    void purgesExpiredDataAndProtectsActiveRebuildHold() {
        insertActiveTenant("001", TenantStatus.ACTIVE);
        stubEmptyRentalResponses("001", false, null);

        // 24개월 초과 날짜(2024-12-18) vs 보관 내 날짜(2024-12-19)
        jdbc.sql("""
                INSERT INTO usage_daily (tenant_id, use_date, rental_count, unique_users)
                VALUES ('001', '2024-12-18', 2, 1), ('001', '2024-12-19', 2, 1)
                """).update();
        byte[] hash = anonKeyHasher.hash("U-OLD");
        jdbc.sql("""
                INSERT INTO daily_user (tenant_id, use_date, anon_key)
                VALUES ('001', '2024-12-18', :hash), ('001', '2024-12-19', :hash)
                """).param("hash", hash).update();

        // 90일 초과 reflected_rental(2026-09-19) vs 보관 내(2026-09-20)
        jdbc.sql("""
                INSERT INTO reflected_rental (rental_id, tenant_id, start_date, is_counted, reflect_source)
                VALUES ('001-old-91d', '001', '2026-09-19', true, 'EVENT'),
                       ('001-keep-90d', '001', '2026-09-20', true, 'EVENT')
                """).update();

        // 1년 초과 recon_run: DONE은 삭제, REBUILDING은 보호
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, source_count, before_count, after_count, is_adjusted, finished_at
                )
                VALUES ('001', 'RENTAL', '2025-12-17', '2025-12-18', 'DAILY', 'DONE', 0, 0, 0, false, :now)
                """).param("now", Timestamp.from(now)).update();
        jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, hold_expires_at, is_adjusted
                )
                VALUES ('001', 'RENTAL', '2025-12-16', '2025-12-18', 'DAILY', 'REBUILDING', :exp, false)
                """).param("exp", Timestamp.from(now.plusSeconds(600))).update();

        reconcileDailyUsage.execute();

        // 24개월 초과 daily_user 삭제 & usage_daily.unique_users NULL
        Integer oldUsers = jdbc.sql("SELECT COUNT(*) FROM daily_user WHERE use_date = '2024-12-18'")
                .query(Integer.class)
                .single();
        Integer keptUsers = jdbc.sql("SELECT COUNT(*) FROM daily_user WHERE use_date = '2024-12-19'")
                .query(Integer.class)
                .single();
        assertThat(oldUsers).isZero();
        assertThat(keptUsers).isEqualTo(1);
        assertThat(jdbc.sql("SELECT unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2024-12-18'")
                        .query(Integer.class)
                        .optional())
                .isEmpty();
        assertThat(jdbc.sql("SELECT unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2024-12-19'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // 90일 초과 reflected_rental 삭제
        assertThat(jdbc.sql("SELECT COUNT(*) FROM reflected_rental WHERE rental_id = '001-old-91d'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM reflected_rental WHERE rental_id = '001-keep-90d'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // 1년 초과 recon_run: DONE 삭제, REBUILDING 유지
        assertThat(jdbc.sql("SELECT COUNT(*) FROM recon_run WHERE batch_date = '2025-12-18' AND status = 'DONE'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM recon_run WHERE batch_date = '2025-12-18' AND status = 'REBUILDING'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-STT-04 D-STT-16: 같은 날 두 번 실행해도 uq_recon_batch로 중복 대조하지 않는다")
    void skipsAlreadyExecutedTargetsOnSameBatchDate() {
        insertActiveTenant("001", TenantStatus.ACTIVE);
        stubEmptyRentalResponses("001", false, null);

        reconcileDailyUsage.execute();
        Integer runsAfterFirst = jdbc.sql(
                        "SELECT COUNT(*) FROM recon_run WHERE tenant_id = '001' AND batch_date = '2026-12-19'")
                .query(Integer.class)
                .single();
        assertThat(runsAfterFirst).isGreaterThan(0);

        reconcileDailyUsage.execute();
        Integer runsAfterSecond = jdbc.sql(
                        "SELECT COUNT(*) FROM recon_run WHERE tenant_id = '001' AND batch_date = '2026-12-19'")
                .query(Integer.class)
                .single();
        assertThat(runsAfterSecond).isEqualTo(runsAfterFirst);
    }

    @Test
    @DisplayName("F-STT-04 D-STT-16: 재구성 중 만료(HOLD_EXPIRED)되어 이벤트가 보류를 풀면 뒤늦은 재구성은 기존 집계를 덮어쓰지 않는다")
    void doesNotOverwriteWhenRebuildHoldExpiredDuringFetch() {
        insertActiveTenant("001", TenantStatus.ACTIVE);
        LocalDate targetDate = LocalDate.of(2026, 12, 18);

        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("001"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("001"), any(), any()))
                .thenReturn(FetchResult.ok(new DailyRentalCountsPage("001", Map.of(targetDate, 2), false, null)));

        // RECOUNT 조회 중에 11분 경과 + 지연 이벤트 도착으로 HOLD_EXPIRED 해제
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("RECOUNT"), eq(targetDate), isNull(), anyInt()))
                .thenAnswer(inv -> {
                    clock.moveTo(
                            OffsetDateTime.parse("2026-12-19T02:11:00+09:00").toZonedDateTime());
                    ride("001", "001-late-ev", "U-LATE", "2026-12-18T05:00:00Z");
                    return FetchResult.ok(new DailyRentalsPage(
                            "001",
                            2,
                            false,
                            null,
                            List.of(
                                    new DailyRentalItem(
                                            "001-a", "U1", Instant.parse("2026-12-18T01:00:00Z"), false, false),
                                    new DailyRentalItem(
                                            "001-b", "U2", Instant.parse("2026-12-18T02:00:00Z"), false, false)),
                            null));
                });

        reconcileDailyUsage.execute();

        // 이벤트가 반영한 1건/1명이 유지되고, 뒤늦은 재구성(2건/2명)이 덮어쓰지 않음
        var dec18 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query()
                .singleRow();
        assertThat(dec18.get("rental_count")).isEqualTo(1);
        assertThat(dec18.get("unique_users")).isEqualTo(1);

        String failReason = jdbc.sql("""
                SELECT fail_reason FROM recon_run
                 WHERE tenant_id = '001' AND recon_kind = 'RENTAL' AND target_date = '2026-12-18'
                """).query(String.class).single();
        assertThat(failReason).isEqualTo("HOLD_EXPIRED");
    }

    @Test
    @DisplayName("F-STT-04 2단계: 24개월 보관 경과 일자 재구성 시 대여 건수만 보정하고 daily_user는 적재하지 않으며 unique_users를 NULL로 둔다")
    void rebuildsExpiredRetentionDateWithoutRepopulatingDailyUsers() {
        insertActiveTenant("001", TenantStatus.ACTIVE);
        LocalDate expiredDate = LocalDate.of(2024, 11, 1);

        jdbc.sql("""
                INSERT INTO recon_pending (tenant_id, recon_kind, target_date, pending_reason)
                VALUES ('001', 'RENTAL', '2024-11-01', 'LATE_EVENT')
                """).update();

        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("001"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("001"), any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(1);
            LocalDate to = inv.getArgument(2);
            Map<LocalDate, Integer> map =
                    (!expiredDate.isBefore(from) && !expiredDate.isAfter(to)) ? Map.of(expiredDate, 1) : Map.of();
            return FetchResult.ok(new DailyRentalCountsPage("001", map, false, null));
        });
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("RECOUNT"), eq(expiredDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        1,
                        false,
                        null,
                        List.of(new DailyRentalItem(
                                "001-exp1", "U-EXP", Instant.parse("2024-11-01T01:00:00Z"), false, false)),
                        null)));

        reconcileDailyUsage.execute();

        var row = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2024-11-01'")
                .query()
                .singleRow();
        assertThat(row.get("rental_count")).isEqualTo(1);
        assertThat(row.get("unique_users")).isNull();

        Integer dailyUserCount = jdbc.sql(
                        "SELECT COUNT(*) FROM daily_user WHERE tenant_id = '001' AND use_date = '2024-11-01'")
                .query(Integer.class)
                .single();
        assertThat(dailyUserCount).isZero();
    }

    @Test
    @DisplayName(
            "F-STT-04 E2: 정정 목록(RESEND_LIST·UNUSED_LIST)과 RECOUNT의 COUNT_MISMATCH 시 기존 집계를 유지하고 recon_pending에 남긴다")
    void recordsCountMismatchOnCorrectionListsAndRecountWithoutOverwriting() {
        insertActiveTenant("001", TenantStatus.ACTIVE);
        ride("001", "001-r1", "U1", "2026-12-18T01:00:00Z");

        // RESEND_LIST: totalCount=2이나 1건만 내려옴 -> COUNT_MISMATCH
        when(regionalRentalPort.fetchDailyRentals(
                        eq("001"), eq("CORRECTED"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        2,
                        false,
                        null,
                        List.of(new DailyRentalItem(
                                "001-c1", "U1", Instant.parse("2026-12-18T01:00:00Z"), false, true)),
                        null)));
        // UNUSED_LIST: totalCount=1이나 0건 내려옴 -> COUNT_MISMATCH
        when(regionalRentalPort.fetchUnusedFixes(eq("001"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("001", 1, false, null, List.of(), null)));
        // 건수 불일치로 RECOUNT 진입 후 totalCount=3이나 1건만 내려옴 -> COUNT_MISMATCH
        when(regionalRentalPort.fetchDailyRentalCounts(eq("001"), any(), any()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalCountsPage("001", Map.of(LocalDate.of(2026, 12, 18), 3), false, null)));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("001"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        3,
                        false,
                        null,
                        List.of(new DailyRentalItem(
                                "001-r1", "U1", Instant.parse("2026-12-18T01:00:00Z"), false, false)),
                        null)));

        reconcileDailyUsage.execute();

        // 기존 집계 1건/1명 유지
        var dec18 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query()
                .singleRow();
        assertThat(dec18.get("rental_count")).isEqualTo(1);
        assertThat(dec18.get("unique_users")).isEqualTo(1);

        // 세 구분 모두 FAILED(COUNT_MISMATCH) + recon_pending 등록
        Integer mismatchRuns = jdbc.sql("""
                SELECT COUNT(*) FROM recon_run
                 WHERE tenant_id = '001' AND target_date = '2026-12-18' AND fail_reason = 'COUNT_MISMATCH'
                """).query(Integer.class).single();
        assertThat(mismatchRuns).isEqualTo(3);

        Integer pendingKinds = jdbc.sql(
                        "SELECT COUNT(*) FROM recon_pending WHERE tenant_id = '001' AND target_date = '2026-12-18'")
                .query(Integer.class)
                .single();
        assertThat(pendingKinds).isEqualTo(3);
    }

    @Test
    @DisplayName(
            "F-STT-04 E1·2단계·D-STT-16·E3 보강: 무응답 시 UNUSED_LIST 대기 보존, RETRY의 정정 승격, 만료 REBUILDING 정리, 14일 이전 closing_date 마감을 처리한다")
    void handlesCorrectionPendingPreservationRetryUpgradeStaleHoldAndOldClosingDate() {
        // 001: RESEND_LIST 무응답 시 UNUSED_LIST의 전날도 recon_pending에 남아야 한다
        insertActiveTenant("001", TenantStatus.ACTIVE);
        when(regionalRentalPort.fetchDailyRentals(eq("001"), anyString(), any(), any(), anyInt()))
                .thenReturn(FetchResult.unavailable());

        // 002: 기존 RETRY pending이 있고 건수가 같아도 UNUSED_LIST 정정으로 강제 재구성되며, 전날 만료 REBUILDING 행을 정리하고 재구성한다
        insertActiveTenant("002", TenantStatus.ACTIVE);
        ride("002", "002-r1", "U1", "2026-12-18T01:00:00Z");
        jdbc.sql("""
                INSERT INTO recon_pending (tenant_id, recon_kind, target_date, pending_reason)
                VALUES ('002', 'RENTAL', '2026-12-18', 'RETRY')
                """).update();
        jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, hold_expires_at, is_adjusted
                )
                VALUES ('002', 'RENTAL', '2026-12-18', '2026-12-18', 'DAILY', 'REBUILDING', '2026-12-18T00:00:00Z', false)
                """).update();
        when(regionalRentalPort.fetchDailyRentals(eq("002"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("002"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage(
                        "002",
                        1,
                        false,
                        null,
                        List.of(new UnusedFixItem("002-r1", LocalDate.of(2026, 12, 18))),
                        null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("002"), any(), any()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalCountsPage("002", Map.of(LocalDate.of(2026, 12, 18), 1), false, null)));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("002"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "002",
                        2,
                        false,
                        null,
                        List.of(
                                new DailyRentalItem("002-r1", "U1", Instant.parse("2026-12-18T01:00:00Z"), true, false),
                                new DailyRentalItem(
                                        "002-r2", "U2", Instant.parse("2026-12-18T02:00:00Z"), false, false)),
                        null)));

        // 003: closing_date가 14일 창 이전(2026-11-20)이어도 대조 후 COMPLETED로 전환
        insertActiveTenant("003", TenantStatus.ENDED);
        stubEmptyRentalResponses("003", true, LocalDate.of(2026, 11, 20));

        reconcileDailyUsage.execute();

        // 001: UNUSED_LIST 2026-12-18 대기 보존
        Integer unusedPending001 = jdbc.sql("""
                SELECT COUNT(*) FROM recon_pending
                 WHERE tenant_id = '001' AND recon_kind = 'UNUSED_LIST' AND target_date = '2026-12-18'
                """).query(Integer.class).single();
        assertThat(unusedPending001).isEqualTo(1);

        // 002: 전날 만료 REBUILDING은 HOLD_EXPIRED, 오늘 재구성 DONE(is_adjusted=true), r1은 is_counted=false, r2 반영
        String staleReason = jdbc.sql("""
                SELECT fail_reason FROM recon_run
                 WHERE tenant_id = '002' AND recon_kind = 'RENTAL' AND batch_date = '2026-12-18'
                """).query(String.class).single();
        assertThat(staleReason).isEqualTo("HOLD_EXPIRED");
        Boolean adjusted = jdbc.sql("""
                SELECT is_adjusted FROM recon_run
                 WHERE tenant_id = '002' AND recon_kind = 'RENTAL' AND target_date = '2026-12-18' AND batch_date = '2026-12-19'
                """).query(Boolean.class).single();
        assertThat(adjusted).isTrue();
        Boolean r1Counted = jdbc.sql("SELECT is_counted FROM reflected_rental WHERE rental_id = '002-r1'")
                .query(Boolean.class)
                .single();
        assertThat(r1Counted).isFalse();

        // 003: 14일 이전 closing_date도 COMPLETED 전환
        ReconScopeResult res003 = getReconScope.execute("003");
        assertThat(res003.isAllCompleted()).isTrue();
        assertThat(res003.getSources().get(0).getClosingDate()).isEqualTo(LocalDate.of(2026, 11, 20));
    }

    @Test
    @DisplayName(
            "API-STT-03 GetReconScope는 잘못된 지자체 번호 400, 사본 없음 404, 대조 대상 미등록 지자체 빈 sources(isAllCompleted=false)를 반환한다")
    void validatesGetReconScopeErrorsAndEmptySources() {
        assertThatThrownBy(() -> getReconScope.execute("12"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_INPUT);

        assertThatThrownBy(() -> getReconScope.execute("999"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_TENANT_NOT_FOUND);

        jdbc.sql("""
                INSERT INTO tenant_snapshot (tenant_id, tenant_name, info_change_no, current_status, applied_no, applied_at, latest_change_no)
                VALUES ('004', '등록대기시', 1, 'REGISTERED', 1, '2026-12-18T00:00:00Z', 1)
                """).update();
        ReconScopeResult emptyScope = getReconScope.execute("004");
        assertThat(emptyScope.isAllCompleted()).isFalse();
        assertThat(emptyScope.getSources()).isEmpty();
    }

    @Test
    @DisplayName(
            "F-STT-04 E1·D-STT-17(PR #597): 1단계 무응답 시 14일 대여 날짜 전체를 FAILED·recon_pending에 남겨 14일 뒤에도 복구하고, 재구성 중 무응답 시 남은 날짜도 기록한다")
    void recordsAllRemainingRentalTargetsOnStage1OrRebuildNoResponse() {
        // 001: 1단계(RESEND_LIST) 무응답 -> 14일 창 전체(12-05~12-18)가 FAILED(NO_RESPONSE) + recon_pending에 남아야 한다
        insertActiveTenant("001", TenantStatus.ACTIVE);
        when(regionalRentalPort.fetchDailyRentals(eq("001"), anyString(), any(), any(), anyInt()))
                .thenReturn(FetchResult.unavailable());

        // 002: 2단계에서 12-06 재구성 첫 페이지 503 무응답 -> 남은 12-07~12-18도 모두 FAILED(NO_RESPONSE) + recon_pending 등록
        insertActiveTenant("002", TenantStatus.ACTIVE);
        when(regionalRentalPort.fetchDailyRentals(eq("002"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("002"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("002"), any(), any()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalCountsPage("002", Map.of(LocalDate.of(2026, 12, 6), 2), false, null)));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("002"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 6)), isNull(), anyInt()))
                .thenReturn(FetchResult.unavailable());

        reconcileDailyUsage.execute();

        Integer rentalPending001 = jdbc.sql(
                        "SELECT COUNT(*) FROM recon_pending WHERE tenant_id = '001' AND recon_kind = 'RENTAL'")
                .query(Integer.class)
                .single();
        assertThat(rentalPending001).isEqualTo(14);

        Integer rentalFailed001 = jdbc.sql("""
                SELECT COUNT(*) FROM recon_run
                 WHERE tenant_id = '001' AND recon_kind = 'RENTAL' AND batch_date = '2026-12-19'
                   AND status = 'FAILED' AND fail_reason = 'NO_RESPONSE'
                """).query(Integer.class).single();
        assertThat(rentalFailed001).isEqualTo(14);

        // 002: 12-05는 DONE(1건), 12-06~12-18은 FAILED(NO_RESPONSE) 13건 + recon_pending 13건
        Integer rentalPending002 = jdbc.sql(
                        "SELECT COUNT(*) FROM recon_pending WHERE tenant_id = '002' AND recon_kind = 'RENTAL'")
                .query(Integer.class)
                .single();
        assertThat(rentalPending002).isEqualTo(13);

        // 15일 뒤(2027-01-03) 001 복구: 14일 창(12-20~01-02) 밖이 된 2026-12-18도 recon_pending을 통해 재구성됨
        clock.moveTo(OffsetDateTime.parse("2027-01-03T02:00:00+09:00").toZonedDateTime());
        reset(regionalRentalPort);
        stubEmptyRentalResponses("002", false, null);
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("001"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("001"), any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(1);
            LocalDate to = inv.getArgument(2);
            LocalDate dec18 = LocalDate.of(2026, 12, 18);
            Map<LocalDate, Integer> counts =
                    (!dec18.isBefore(from) && !dec18.isAfter(to)) ? Map.of(dec18, 1) : Map.of();
            return FetchResult.ok(new DailyRentalCountsPage("001", counts, false, null));
        });
        when(regionalRentalPort.fetchDailyRentals(
                        eq("001"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        1,
                        false,
                        null,
                        List.of(new DailyRentalItem(
                                "001-late-18", "U18", Instant.parse("2026-12-18T01:00:00Z"), false, false)),
                        null)));

        reconcileDailyUsage.execute();

        Integer countDec18 = jdbc.sql(
                        "SELECT rental_count FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query(Integer.class)
                .single();
        assertThat(countDec18).isEqualTo(1);
        Integer remainingPending001 = jdbc.sql("SELECT COUNT(*) FROM recon_pending WHERE tenant_id = '001'")
                .query(Integer.class)
                .single();
        assertThat(remainingPending001).isZero();
    }

    @Test
    @DisplayName(
            "F-STT-04(PR #597): reconcile-cron 키, 지자체 사본 대조 예외 격리, 배치 건너뜀 시 누락 정정일 채움, 실패 시 before_count 통계 수치를 검증한다")
    void verifiesCronKeyTenantCopyIsolationMissedCorrectionDatesAndFailBeforeCount() throws Exception {
        // 1) 스케줄 설정 키 검증
        var scheduled = DailyReconcileScheduler.class
                .getMethod("runDailyReconcile")
                .getAnnotation(org.springframework.scheduling.annotation.Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.cron()).isEqualTo("${moduta.statistics.reconcile-cron:0 0 2 * * *}");

        // 2) ReconcileTenantCopies 지자체 001 예외가 002 사본·대여 대조를 막지 않음
        insertActiveTenant("001", TenantStatus.ACTIVE);
        insertActiveTenant("002", TenantStatus.ACTIVE);
        when(tenantSyncPort.fetchTenantStatus("001")).thenThrow(new RuntimeException("boom"));
        when(tenantSyncPort.fetchTenantStatus("002"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        "002", TenantStatus.PAUSED, 3L, Instant.parse("2026-12-19T00:00:00Z"), 3L, null)));
        stubEmptyRentalResponses("001", false, null);

        // 002: 기존 12-18 집계 2건인데 RECOUNT 2페이지 실패 -> before_count는 보정 전 통계 수치 2로 남아야 함
        ride("002", "002-b1", "U1", "2026-12-18T01:00:00Z");
        ride("002", "002-b2", "U2", "2026-12-18T02:00:00Z");
        when(regionalRentalPort.fetchDailyRentals(eq("002"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("002"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("002"), any(), any()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalCountsPage("002", Map.of(LocalDate.of(2026, 12, 18), 3), false, null)));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("002"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "002",
                        3,
                        false,
                        null,
                        List.of(new DailyRentalItem(
                                "002-b1", "U1", Instant.parse("2026-12-18T01:00:00Z"), false, false)),
                        "c2")));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("002"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 18)), eq("c2"), anyInt()))
                .thenReturn(FetchResult.unavailable());

        reconcileDailyUsage.execute();

        String status002 = jdbc.sql("SELECT current_status FROM tenant_snapshot WHERE tenant_id = '002'")
                .query(String.class)
                .single();
        assertThat(status002).isEqualTo("PAUSED");

        Integer failBeforeCount = jdbc.sql("""
                SELECT before_count FROM recon_run
                 WHERE tenant_id = '002' AND recon_kind = 'RENTAL' AND target_date = '2026-12-18'
                """).query(Integer.class).single();
        assertThat(failBeforeCount).isEqualTo(2);

        // 3) 12/20 건너뛰고 12/21 실행 시 001의 빠진 정정일 12/19와 12/20 모두 대조됨
        clock.moveTo(OffsetDateTime.parse("2026-12-21T02:00:00+09:00").toZonedDateTime());
        stubEmptyRentalResponses("002", false, null);
        reconcileDailyUsage.execute();

        Integer resendDates001 = jdbc.sql("""
                SELECT COUNT(*) FROM recon_run
                 WHERE tenant_id = '001' AND recon_kind = 'RESEND_LIST'
                   AND target_date IN ('2026-12-19', '2026-12-20') AND status = 'DONE'
                """).query(Integer.class).single();
        assertThat(resendDates001).isEqualTo(2);
    }

    @Test
    @DisplayName(
            "F-STT-04·API-STT-03(PR #597 2회차): 보류 직후 예외 시 대기 보존, 90일 초과 이벤트 보류 직렬화, 중복 rentalId COUNT_MISMATCH, 이름 저장 예외 격리, pendingCount>0 완료 거절을 검증한다")
    void verifiesCodeRabbitFindingsFixes() {
        // 1) 이름 저장 예외(101자) 격리: 001 이름 저장 실패해도 002 이름 저장·대여 대조가 계속 진행됨
        when(tenantSyncPort.fetchTenantInfoList())
                .thenReturn(Optional.of(
                        List.of(new TenantInfoItem("001", "가".repeat(101), 1L), new TenantInfoItem("002", "정상시", 1L))));
        when(tenantSyncPort.fetchTenantStatus("002"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        "002", TenantStatus.ACTIVE, 1L, Instant.parse("2026-12-01T00:00:00Z"), 1L, null)));
        insertActiveTenant("001", TenantStatus.ACTIVE);
        stubEmptyRentalResponses("001", false, null);

        // 2) 002: 12-05(창 가장 오래된 날) REBUILDING 보류 커밋 직후 RuntimeException -> RETRY 대기 행이 이미 커밋되어 남아야 함
        when(regionalRentalPort.fetchDailyRentals(eq("002"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("002"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("002"), any(), any()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalCountsPage("002", Map.of(LocalDate.of(2026, 12, 5), 2), false, null)));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("002"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 5)), isNull(), anyInt()))
                .thenThrow(new RuntimeException("crash-after-hold"));

        reconcileDailyUsage.execute();

        String name002 = jdbc.sql("SELECT tenant_name FROM tenant_snapshot WHERE tenant_id = '002'")
                .query(String.class)
                .single();
        assertThat(name002).isEqualTo("정상시");

        Integer pendingDec05 = jdbc.sql("""
                SELECT COUNT(*) FROM recon_pending
                 WHERE tenant_id = '002' AND recon_kind = 'RENTAL' AND target_date = '2026-12-05'
                """).query(Integer.class).single();
        assertThat(pendingDec05).isEqualTo(1);

        // 3) 중복 rentalId(totalCount=2이나 고유 ID 1건) -> COUNT_MISMATCH로 실패하고 기존 집계 유지
        insertActiveTenant("003", TenantStatus.ACTIVE);
        ride("003", "003-orig", "U1", "2026-12-18T01:00:00Z");
        when(regionalRentalPort.fetchDailyRentals(eq("003"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("003", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("003"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("003", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("003"), any(), any()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalCountsPage("003", Map.of(LocalDate.of(2026, 12, 18), 2), false, null)));
        when(regionalRentalPort.fetchDailyRentals(
                        eq("003"), eq("RECOUNT"), eq(LocalDate.of(2026, 12, 18)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "003",
                        2,
                        false,
                        null,
                        List.of(
                                new DailyRentalItem(
                                        "003-dup", "U1", Instant.parse("2026-12-18T01:00:00Z"), false, false),
                                new DailyRentalItem(
                                        "003-dup", "U1", Instant.parse("2026-12-18T01:00:00Z"), false, false)),
                        null)));
        reconcileDailyUsage.execute();

        String failReason003 = jdbc.sql("""
                SELECT fail_reason FROM recon_run
                 WHERE tenant_id = '003' AND recon_kind = 'RENTAL' AND target_date = '2026-12-18'
                """).query(String.class).single();
        assertThat(failReason003).isEqualTo("COUNT_MISMATCH");

        // 4) 90일 초과 EV-RNT-03이 REBUILDING 보류 중 도착하면 ReconciliationInProgressException으로 보류
        jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, hold_expires_at, is_adjusted
                )
                VALUES ('001', 'RENTAL', '2026-08-01', '2026-12-19', 'LATE_EVENT', 'REBUILDING', :exp, false)
                """)
                .param("exp", Timestamp.from(Instant.now().plusSeconds(600)))
                .update();
        assertThatThrownBy(() -> ride("001", "001-old-ev", "U-OLD", "2026-08-01T01:00:00Z"))
                .isInstanceOf(ReconciliationInProgressException.class);

        // 5) API-STT-03·D-STT-17: COMPLETED 뒤 90일 초과 이벤트 도착 시 ACTIVE로 되돌아 isAllCompleted=false가 되고,
        // 다음 일일 대조에서 그 날짜를 재구성한 뒤 다시 COMPLETED(isAllCompleted=true)로 전환된다
        insertActiveTenant("004", TenantStatus.ENDED);
        jdbc.sql("""
                INSERT INTO recon_scope (tenant_id, source_service, scope_status, closing_date, last_done_date, closed_at)
                VALUES ('004', 'RENTAL', 'COMPLETED', '2026-12-10', '2026-12-10', '2026-12-11T02:00:00+09:00')
                """).update();
        assertThat(getReconScope.execute("004").isAllCompleted()).isTrue();

        ride("004", "004-old-closed", "U-OLD", "2026-08-01T01:00:00Z");
        ReconScopeResult reopened = getReconScope.execute("004");
        assertThat(reopened.isAllCompleted()).isFalse();
        assertThat(reopened.getSources().get(0).getScopeStatus()).isEqualTo("ACTIVE");
        assertThat(reopened.getSources().get(0).getPendingCount()).isEqualTo(1);
        assertThat(reopened.getSources().get(0).getClosedAt()).isNull();

        when(regionalRentalPort.fetchDailyRentals(eq("004"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalsPage("004", 0, true, LocalDate.of(2026, 12, 10), List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("004"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(
                        new UnusedFixesPage("004", 0, true, LocalDate.of(2026, 12, 10), List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("004"), any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(1);
            LocalDate to = inv.getArgument(2);
            LocalDate aug01 = LocalDate.of(2026, 8, 1);
            Map<LocalDate, Integer> counts =
                    (!aug01.isBefore(from) && !aug01.isAfter(to)) ? Map.of(aug01, 1) : Map.of();
            return FetchResult.ok(new DailyRentalCountsPage("004", counts, true, LocalDate.of(2026, 12, 10)));
        });
        when(regionalRentalPort.fetchDailyRentals(
                        eq("004"), eq("RECOUNT"), eq(LocalDate.of(2026, 8, 1)), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "004",
                        1,
                        true,
                        LocalDate.of(2026, 12, 10),
                        List.of(new DailyRentalItem(
                                "004-old-closed", "U-OLD", Instant.parse("2026-08-01T01:00:00Z"), false, false)),
                        null)));

        clock.moveTo(OffsetDateTime.parse("2026-12-20T02:00:00+09:00").toZonedDateTime());
        stubEmptyRentalResponses("002", false, null);
        stubEmptyRentalResponses("003", false, null);
        reconcileDailyUsage.execute();

        ReconScopeResult reCompleted = getReconScope.execute("004");
        assertThat(reCompleted.isAllCompleted()).isTrue();
        assertThat(reCompleted.getSources().get(0).getScopeStatus()).isEqualTo("COMPLETED");
        assertThat(reCompleted.getSources().get(0).getPendingCount()).isZero();
        assertThat(reCompleted.getSources().get(0).getClosedAt()).isNotNull();
        Integer aug01Count = jdbc.sql(
                        "SELECT rental_count FROM usage_daily WHERE tenant_id = '004' AND use_date = '2026-08-01'")
                .query(Integer.class)
                .single();
        assertThat(aug01Count).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "F-STT-04 D-STT-22(#609): 탈퇴 회원(userId=null)이 섞인 RECOUNT·CORRECTED를 처리하고 요금 없이 종료 회원의 키를 지우며 ck_usage_count를 지킨다")
    void reconcilesWithdrawnUserRentalsFollowingDStt22AndCompletesScope() {
        // 001: A·B·C가 1회씩 이용 -> B 탈퇴(userId=null), C 미이용 정정(isNoCharge=true)
        // 결과: 대여 2건(A, B), 실이용자 2명(hash(A), hash(B)), hash(C) 삭제
        insertActiveTenant("001", TenantStatus.ENDED);
        LocalDate targetDate = LocalDate.of(2026, 12, 18);
        ride("001", "001-rA", "UA", "2026-12-18T01:00:00Z");
        ride("001", "001-rB", "UB", "2026-12-18T02:00:00Z");
        ride("001", "001-rC", "UC", "2026-12-18T03:00:00Z");

        // CORRECTED 목록에도 userId=null 대여가 포함됨(원래 시작일 2026-11-10)
        LocalDate oldCorrectedDate = LocalDate.of(2026, 11, 10);
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("CORRECTED"), eq(targetDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        1,
                        true,
                        targetDate,
                        List.of(new DailyRentalItem(
                                "001-oldW", null, Instant.parse("2026-11-10T01:00:00Z"), false, true)),
                        null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("001"), eq(targetDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage(
                        "001", 1, true, targetDate, List.of(new UnusedFixItem("001-rC", targetDate)), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("001"), any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(1);
            LocalDate to = inv.getArgument(2);
            Map<LocalDate, Integer> counts = new java.util.HashMap<>();
            if (!targetDate.isBefore(from) && !targetDate.isAfter(to)) {
                counts.put(targetDate, 2);
            }
            if (!oldCorrectedDate.isBefore(from) && !oldCorrectedDate.isAfter(to)) {
                counts.put(oldCorrectedDate, 1);
            }
            return FetchResult.ok(new DailyRentalCountsPage("001", counts, true, targetDate));
        });
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("RECOUNT"), eq(targetDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        3,
                        true,
                        targetDate,
                        List.of(
                                new DailyRentalItem(
                                        "001-rA", "UA", Instant.parse("2026-12-18T01:00:00Z"), false, false),
                                new DailyRentalItem(
                                        "001-rB", null, Instant.parse("2026-12-18T02:00:00Z"), false, false),
                                new DailyRentalItem(
                                        "001-rC", "UC", Instant.parse("2026-12-18T03:00:00Z"), true, false)),
                        null)));
        // 기존 daily_user가 비어 있는 2026-11-10에 userId=null 유효 대여 1건 -> 1건/0명(오차 ① 수용)
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("RECOUNT"), eq(oldCorrectedDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001",
                        1,
                        true,
                        targetDate,
                        List.of(new DailyRentalItem(
                                "001-oldW", null, Instant.parse("2026-11-10T01:00:00Z"), false, false)),
                        null)));

        // 002: 탈퇴 회원 2명(UB, UD) 중 1명만 유효, 1명은 미이용 정정 -> 기존 키 중 anon_key 순 1개만 남아 ck_usage_count 준수
        insertActiveTenant("002", TenantStatus.ACTIVE);
        ride("002", "002-rA", "UA", "2026-12-18T01:00:00Z");
        ride("002", "002-rB", "UB", "2026-12-18T02:00:00Z");
        ride("002", "002-rD", "UD", "2026-12-18T03:00:00Z");
        when(regionalRentalPort.fetchDailyRentals(eq("002"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("002"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("002", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("002"), any(), any()))
                .thenReturn(FetchResult.ok(new DailyRentalCountsPage("002", Map.of(targetDate, 2), false, null)));
        when(regionalRentalPort.fetchDailyRentals(eq("002"), eq("RECOUNT"), eq(targetDate), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "002",
                        3,
                        false,
                        null,
                        List.of(
                                new DailyRentalItem(
                                        "002-rA", "UA", Instant.parse("2026-12-18T01:00:00Z"), false, false),
                                new DailyRentalItem(
                                        "002-rB", null, Instant.parse("2026-12-18T02:00:00Z"), false, false),
                                new DailyRentalItem(
                                        "002-rD", null, Instant.parse("2026-12-18T03:00:00Z"), true, false)),
                        null)));

        reconcileDailyUsage.execute();

        // 001: 12-18은 2건/2명(hash(A), hash(B) 유지, hash(C) 삭제), 11-10은 1건/0명, API-STT-03 COMPLETED
        var dec18 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query()
                .singleRow();
        assertThat(dec18.get("rental_count")).isEqualTo(2);
        assertThat(dec18.get("unique_users")).isEqualTo(2);
        List<byte[]> keys001 = jdbc.sql(
                        "SELECT anon_key FROM daily_user WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query((rs, rowNum) -> rs.getBytes("anon_key"))
                .list();
        assertThat(keys001).containsExactlyInAnyOrder(anonKeyHasher.hash("UA"), anonKeyHasher.hash("UB"));

        var nov10 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-11-10'")
                .query()
                .singleRow();
        assertThat(nov10.get("rental_count")).isEqualTo(1);
        assertThat(nov10.get("unique_users")).isEqualTo(0);

        ReconScopeResult scope001 = getReconScope.execute("001");
        assertThat(scope001.isAllCompleted()).isTrue();
        assertThat(scope001.getSources().get(0).getScopeStatus()).isEqualTo("COMPLETED");

        // 002: 대여 2건, 실이용자 2명(hash(UA) + hash(UB)/hash(UD) 중 anon_key 오름차순으로 작은 키 1개)
        var dec18Tenant002 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '002' AND use_date = '2026-12-18'")
                .query()
                .singleRow();
        assertThat(dec18Tenant002.get("rental_count")).isEqualTo(2);
        assertThat(dec18Tenant002.get("unique_users")).isEqualTo(2);
        byte[] keyUA = anonKeyHasher.hash("UA");
        byte[] keyUB = anonKeyHasher.hash("UB");
        byte[] keyUD = anonKeyHasher.hash("UD");
        byte[] expectedSmallerWithdrawnKey = Arrays.compareUnsigned(keyUB, keyUD) <= 0 ? keyUB : keyUD;
        List<byte[]> keysBeforeRerun = jdbc.sql(
                        "SELECT anon_key FROM daily_user WHERE tenant_id = '002' AND use_date = '2026-12-18' ORDER BY anon_key ASC")
                .query((rs, rowNum) -> rs.getBytes("anon_key"))
                .list();
        assertThat(keysBeforeRerun).containsExactlyInAnyOrder(keyUA, expectedSmallerWithdrawnKey);

        // 다음 날 같은 목록으로 다시 대조(강제 재구성)해도 동일한 키 집합과 수치가 유지되고 DONE·pending 삭제가 완료된다
        clock.moveTo(OffsetDateTime.parse("2026-12-20T02:00:00+09:00").toZonedDateTime());
        jdbc.sql("""
                INSERT INTO recon_pending (tenant_id, recon_kind, target_date, pending_reason)
                VALUES ('002', 'RENTAL', '2026-12-18', 'UNUSED_CORRECTION')
                """).update();
        reconcileDailyUsage.execute();

        List<byte[]> keysAfterRerun = jdbc.sql(
                        "SELECT anon_key FROM daily_user WHERE tenant_id = '002' AND use_date = '2026-12-18' ORDER BY anon_key ASC")
                .query((rs, rowNum) -> rs.getBytes("anon_key"))
                .list();
        assertThat(keysAfterRerun).containsExactlyElementsOf(keysBeforeRerun);
        var rerunRecord = jdbc.sql("""
                SELECT status, is_adjusted FROM recon_run
                 WHERE tenant_id = '002' AND recon_kind = 'RENTAL'
                   AND target_date = '2026-12-18' AND batch_date = '2026-12-20'
                """).query().singleRow();
        assertThat(rerunRecord.get("status")).isEqualTo("DONE");
        assertThat(rerunRecord.get("is_adjusted")).isEqualTo(true);
        Integer rerunPendingLeft = jdbc.sql("""
                SELECT COUNT(*) FROM recon_pending
                 WHERE tenant_id = '002' AND recon_kind = 'RENTAL' AND target_date = '2026-12-18'
                """).query(Integer.class).single();
        assertThat(rerunPendingLeft).isZero();
    }

    @Test
    @DisplayName("F-STT-04 D-STT-22 동시성(#609, #819): 두 pod가 같은 날짜 재구성에서 실제로 겹쳐도 결과는 2건·2명으로 같고 중복 재구성하지 않는다")
    void producesSameResultWhenTwoPodsReconcileWithdrawnUserConcurrently() throws Exception {
        insertActiveTenant("001", TenantStatus.ACTIVE);
        LocalDate targetDate = LocalDate.of(2026, 12, 18);
        ride("001", "001-pA", "UA", "2026-12-18T01:00:00Z");
        ride("001", "001-pB", "UB", "2026-12-18T02:00:00Z");
        ride("001", "001-pC", "UC", "2026-12-18T03:00:00Z");

        CyclicBarrier bothAtCounts = new CyclicBarrier(2);
        CountDownLatch otherFinished = new CountDownLatch(1);
        AtomicInteger countsCalls = new AtomicInteger();
        AtomicInteger recountCalls = new AtomicInteger();

        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq("001"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage("001", 0, false, null, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq("001"), any(), any())).thenAnswer(inv -> {
            countsCalls.incrementAndGet();
            bothAtCounts.await(10, TimeUnit.SECONDS);
            return FetchResult.ok(new DailyRentalCountsPage("001", Map.of(targetDate, 2), false, null));
        });
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("RECOUNT"), eq(targetDate), isNull(), anyInt()))
                .thenAnswer(inv -> {
                    if (recountCalls.incrementAndGet() > 1) {
                        otherFinished.countDown();
                    } else {
                        boolean released = otherFinished.await(10, TimeUnit.SECONDS);
                        assertThat(released).isTrue();
                    }
                    return FetchResult.ok(new DailyRentalsPage(
                            "001",
                            3,
                            false,
                            null,
                            List.of(
                                    new DailyRentalItem(
                                            "001-pA", "UA", Instant.parse("2026-12-18T01:00:00Z"), false, false),
                                    new DailyRentalItem(
                                            "001-pB", null, Instant.parse("2026-12-18T02:00:00Z"), false, false),
                                    new DailyRentalItem(
                                            "001-pC", "UC", Instant.parse("2026-12-18T03:00:00Z"), true, false)),
                            null));
                });

        try (var pool = Executors.newFixedThreadPool(2)) {
            var f1 = pool.submit(() -> {
                try {
                    reconcileDailyUsage.execute();
                } finally {
                    otherFinished.countDown();
                }
            });
            var f2 = pool.submit(() -> {
                try {
                    reconcileDailyUsage.execute();
                } finally {
                    otherFinished.countDown();
                }
            });
            f1.get(15, TimeUnit.SECONDS);
            f2.get(15, TimeUnit.SECONDS);
        }

        assertThat(countsCalls.get()).isEqualTo(2);
        assertThat(recountCalls.get()).isEqualTo(1);
        var dec18 = jdbc.sql(
                        "SELECT rental_count, unique_users FROM usage_daily WHERE tenant_id = '001' AND use_date = '2026-12-18'")
                .query()
                .singleRow();
        assertThat(dec18.get("rental_count")).isEqualTo(2);
        assertThat(dec18.get("unique_users")).isEqualTo(2);
        Integer rebuildingLeft = jdbc.sql("SELECT COUNT(*) FROM recon_run WHERE status = 'REBUILDING'")
                .query(Integer.class)
                .single();
        assertThat(rebuildingLeft).isZero();
    }

    private void insertActiveTenant(String tenantId, TenantStatus status) {
        jdbc.sql("""
                INSERT INTO tenant_snapshot (
                    tenant_id, tenant_name, info_change_no, current_status, applied_no, applied_at,
                    latest_change_no, history_confirmed_no, is_listed, first_active_date
                )
                VALUES (
                    :tenantId, '테스트시', 1, :status, 2, '2026-11-01T00:00:00Z',
                    2, 2, true, '2026-11-01'
                )
                """).param("tenantId", tenantId).param("status", status.name()).update();
    }

    private void stubEmptyRentalResponses(String tenantId, boolean closed, LocalDate closedDate) {
        when(regionalRentalPort.fetchDailyRentals(eq(tenantId), eq("CORRECTED"), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(tenantId, 0, closed, closedDate, List.of(), null)));
        when(regionalRentalPort.fetchUnusedFixes(eq(tenantId), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new UnusedFixesPage(tenantId, 0, closed, closedDate, List.of(), null)));
        when(regionalRentalPort.fetchDailyRentalCounts(eq(tenantId), any(), any()))
                .thenReturn(FetchResult.ok(new DailyRentalCountsPage(tenantId, Map.of(), closed, closedDate)));
    }

    private void ride(String tenantId, String rentalId, String userId, String startedAtIso) {
        reflectRideEnded.execute(ReflectRideEndedCommand.builder()
                .tenantId(tenantId)
                .rentalId(rentalId)
                .userId(userId)
                .startedAt(Instant.parse(startedAtIso))
                .noCharge(false)
                .correction(false)
                .build());
    }
}
