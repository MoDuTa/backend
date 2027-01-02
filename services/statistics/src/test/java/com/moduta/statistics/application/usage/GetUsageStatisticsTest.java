package com.moduta.statistics.application.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.statistics.application.aggregate.ReflectRideEnded;
import com.moduta.statistics.application.aggregate.ReflectTenantCreated;
import com.moduta.statistics.application.aggregate.ReflectTenantStatusChanged;
import com.moduta.statistics.application.aggregate.dto.ReflectRideEndedCommand;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantCreatedCommand;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantStatusChangedCommand;
import com.moduta.statistics.application.usage.dto.GetUsageStatisticsCommand;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult;
import com.moduta.statistics.domain.StatisticsErrorCode;
import com.moduta.statistics.domain.usage.AnonKeyHasher;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@SpringBootTest
class GetUsageStatisticsTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        @Primary
        MovableClock testClock() {
            return MovableClock.at("2026-12-19T14:00:00");
        }
    }

    @Autowired
    MovableClock clock;

    @Autowired
    GetUsageStatistics getUsageStatistics;

    @Autowired
    ReflectRideEnded reflectRideEnded;

    @Autowired
    ReflectTenantCreated reflectTenantCreated;

    @Autowired
    ReflectTenantStatusChanged reflectTenantStatusChanged;

    @Autowired
    AnonKeyHasher anonKeyHasher;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void resetClock() {
        clock.moveTo(OffsetDateTime.parse("2026-12-19T14:00:00+09:00").toZonedDateTime());
    }

    @Test
    @DisplayName("F-STT-01, R-STT-03·05 전국 조회 시 교차 지자체 실이용자를 중복 제거하고 목록 외 지자체 대여는 합계에만 포함한다")
    void queriesNationalUsageWithCrossTenantDeduplicationAndListedTenants() {
        // 001 활성, 002 운영 종료(목록 유지), 003 등록 대기(목록 제외)
        registerAndActivate("001", "서울특별시", false);
        registerAndActivate("002", "대전광역시", true);
        reflectTenantCreated.execute(ReflectTenantCreatedCommand.builder()
                .tenantId("003")
                .tenantName("준비시")
                .infoChangeNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedNo(1)
                .latestChangeNo(1)
                .appliedAt(Instant.parse("2026-11-01T00:00:00Z"))
                .build());

        // 조회 기간: 2026-12-15 ~ 2026-12-19 (5일), 직전 동기간: 2026-12-10 ~ 2026-12-14 (5일)
        // 직전 동기간: U1(001) 2건
        ride("001", "001-p1", "U1", "2026-12-11T01:00:00Z");
        ride("001", "001-p2", "U1", "2026-12-12T01:00:00Z");

        // 현재 기간: U1이 001(2건)·002(1건) 모두 이용, U2가 001(1건) 이용, U3가 목록 외 003(1건) 이용
        ride("001", "001-c1", "U1", "2026-12-15T01:00:00Z");
        ride("001", "001-c2", "U1", "2026-12-16T01:00:00Z");
        ride("001", "001-c3", "U2", "2026-12-16T02:00:00Z");
        ride("002", "002-c1", "U1", "2026-12-18T01:00:00Z");
        ride("003", "003-c1", "U3", "2026-12-19T01:00:00Z");

        UsageStatisticsResult result = getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                .startDate("2026-12-15")
                .endDate("2026-12-19")
                .unit("DAY")
                .build());

        assertThat(result.getScope()).isEqualTo("NATIONAL");
        assertThat(result.getPeriod().getDays()).isEqualTo(5);
        assertThat(result.getPeriod().getPreviousStartDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(result.getPeriod().getPreviousEndDate()).isEqualTo(LocalDate.of(2026, 12, 14));

        // 전국 합계: 대여 5건(003 포함), 실이용자 3명(U1, U2, U3), 직전 2건/1명
        assertThat(result.getSummary().getTenantId()).isNull();
        assertThat(result.getSummary().getRentalCount()).isEqualTo(5L);
        assertThat(result.getSummary().getUniqueUsers()).isEqualTo(3L);
        assertThat(result.getSummary().getPreviousRentalCount()).isEqualTo(2L);
        assertThat(result.getSummary().getRentalCountChange()).isEqualTo(3L);
        assertThat(result.getSummary().getRentalCountChangeRate()).isEqualByComparingTo(new BigDecimal("150.0"));
        assertThat(result.getSummary().getPreviousUniqueUsers()).isEqualTo(1L);
        assertThat(result.getSummary().getUniqueUsersChange()).isEqualTo(2L);
        assertThat(result.getSummary().getUniqueUsersChangeRate()).isEqualByComparingTo(new BigDecimal("200.0"));
        assertThat(result.getSummary().getReflectedAt()).isNotNull();

        // DAY 추이: 12-17(0건) 빈 구간 포함 5개 점
        assertThat(result.getTrend()).hasSize(5);
        assertThat(result.getTrend().get(2).getBucketStartDate()).isEqualTo(LocalDate.of(2026, 12, 17));
        assertThat(result.getTrend().get(2).getRentalCount()).isZero();
        assertThat(result.getTrend().get(2).getUniqueUsers()).isZero();

        // 지자체 목록: is_listed=true인 001(ACTIVE), 002(ENDED)만 오름차순 (003 제외)
        assertThat(result.getTenants()).hasSize(2);
        assertThat(result.getTenants().get(0).getTenantId()).isEqualTo("001");
        assertThat(result.getTenants().get(0).getTenantStatus()).isEqualTo("ACTIVE");
        assertThat(result.getTenants().get(0).getRentalCount()).isEqualTo(3L);
        assertThat(result.getTenants().get(0).getUniqueUsers()).isEqualTo(2L);
        assertThat(result.getTenants().get(1).getTenantId()).isEqualTo("002");
        assertThat(result.getTenants().get(1).getTenantStatus()).isEqualTo("ENDED");
        assertThat(result.getTenants().get(1).getRentalCount()).isEqualTo(1L);
        assertThat(result.getTenants().get(1).getUniqueUsers()).isEqualTo(1L);
    }

    @Test
    @DisplayName("F-STT-01 특정 지자체 조회는 해당 지자체 요약·추이만 반환하고 미등록 지자체도 0건으로 응답한다")
    void queriesSingleTenantAndUnknownTenant() {
        registerAndActivate("001", "서울특별시", false);
        ride("001", "001-t1", "U1", "2026-12-18T01:00:00Z");

        UsageStatisticsResult seoul = getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                .startDate("2026-12-18")
                .endDate("2026-12-19")
                .unit("DAY")
                .tenantId("001")
                .build());

        assertThat(seoul.getScope()).isEqualTo("TENANT");
        assertThat(seoul.getSummary().getTenantId()).isEqualTo("001");
        assertThat(seoul.getSummary().getTenantName()).isEqualTo("서울특별시");
        assertThat(seoul.getSummary().getTenantStatus()).isEqualTo("ACTIVE");
        assertThat(seoul.getSummary().getRentalCount()).isEqualTo(1L);
        assertThat(seoul.getSummary().getRentalCountChange()).isEqualTo(1L);
        assertThat(seoul.getSummary().getRentalCountChangeRate()).isNull();
        assertThat(seoul.getSummary().getRentalCountChangeRateUnavailableReason())
                .isEqualTo("NO_PREVIOUS");
        assertThat(seoul.getTenants()).isEmpty();

        // 사본 없는 지자체 999 -> 대여 기록이 있어도 거절하지 않고 0건 + 이름/상태 null
        ride("999", "999-t1", "U9", "2026-12-18T01:00:00Z");
        UsageStatisticsResult unknown = getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                .startDate("2026-12-18")
                .endDate("2026-12-19")
                .unit("DAY")
                .tenantId("999")
                .build());

        assertThat(unknown.getScope()).isEqualTo("TENANT");
        assertThat(unknown.getSummary().getTenantName()).isNull();
        assertThat(unknown.getSummary().getTenantStatus()).isNull();
        assertThat(unknown.getSummary().getRentalCount()).isZero();
        assertThat(unknown.getSummary().getUniqueUsers()).isZero();
        assertThat(unknown.getSummary().getPreviousRentalCount()).isZero();
        assertThat(unknown.getSummary().getPreviousUniqueUsers()).isZero();
        assertThat(unknown.getSummary().getReflectedAt()).isNull();
        assertThat(unknown.getTrend()).allSatisfy(point -> {
            assertThat(point.getRentalCount()).isZero();
            assertThat(point.getUniqueUsers()).isZero();
        });
        assertThat(unknown.getTenants()).isEmpty();

        // 등록 대기만 거친 목록 외 지자체 003 -> 대여 기록이 있어도 사본 이름·상태와 함께 0건 응답(API-STT-01, R-STT-05)
        reflectTenantCreated.execute(ReflectTenantCreatedCommand.builder()
                .tenantId("003")
                .tenantName("준비시")
                .infoChangeNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedNo(1)
                .latestChangeNo(1)
                .appliedAt(Instant.parse("2026-11-01T00:00:00Z"))
                .build());
        ride("003", "003-t1", "U3", "2026-12-18T01:00:00Z");

        UsageStatisticsResult unlisted = getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                .startDate("2026-12-18")
                .endDate("2026-12-19")
                .unit("DAY")
                .tenantId("003")
                .build());

        assertThat(unlisted.getScope()).isEqualTo("TENANT");
        assertThat(unlisted.getSummary().getTenantName()).isEqualTo("준비시");
        assertThat(unlisted.getSummary().getTenantStatus()).isEqualTo("REGISTERED");
        assertThat(unlisted.getSummary().getRentalCount()).isZero();
        assertThat(unlisted.getSummary().getUniqueUsers()).isZero();
        assertThat(unlisted.getSummary().getReflectedAt()).isNull();
        assertThat(unlisted.getTrend()).allSatisfy(point -> {
            assertThat(point.getRentalCount()).isZero();
            assertThat(point.getUniqueUsers()).isZero();
        });
        assertThat(unlisted.getTenants()).isEmpty();
    }

    @Test
    @DisplayName("F-STT-01, D-STT-11 24개월 보관 경과(직전 동기간만 경과 vs 조회 기간 경과)를 정확히 구분해 RETENTION_EXPIRED로 답한다")
    void handles24MonthRetentionExpirationForPreviousAndCurrentPeriods() {
        registerAndActivate("001", "서울특별시", false);
        // today = 2026-12-19 -> oldestRetainedDate = 2024-12-19
        jdbc.sql("""
                INSERT INTO usage_daily (tenant_id, use_date, rental_count, unique_users, reflected_at)
                VALUES ('001', '2025-01-10', 4, 2, '2025-01-10T10:00:00+09:00'),
                       ('001', '2024-12-10', 3, NULL, '2024-12-10T10:00:00+09:00')
                """).update();
        jdbc.sql(
                        "INSERT INTO daily_user (tenant_id, use_date, anon_key) VALUES ('001', '2025-01-10', :k1), ('001', '2025-01-10', :k2)")
                .param("k1", anonKeyHasher.hash("U1"))
                .param("k2", anonKeyHasher.hash("U2"))
                .update();

        // Case 1: 조회 기간(2025-01-01~2025-01-31)은 24개월 이내, 직전 동기간(2024-12-01~2024-12-31)만 경과
        UsageStatisticsResult onlyPrevExpired = getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                .startDate("2025-01-01")
                .endDate("2025-01-31")
                .unit("MONTH")
                .tenantId("001")
                .build());

        assertThat(onlyPrevExpired.getSummary().getRentalCount()).isEqualTo(4L);
        assertThat(onlyPrevExpired.getSummary().getUniqueUsers()).isEqualTo(2L);
        assertThat(onlyPrevExpired.getSummary().getUniqueUsersUnavailableReason())
                .isNull();
        assertThat(onlyPrevExpired.getSummary().getPreviousUniqueUsers()).isNull();
        assertThat(onlyPrevExpired.getSummary().getUniqueUsersChange()).isNull();
        assertThat(onlyPrevExpired.getSummary().getUniqueUsersChangeRate()).isNull();
        assertThat(onlyPrevExpired.getSummary().getUniqueUsersChangeUnavailableReason())
                .isEqualTo("RETENTION_EXPIRED");

        // Case 2: 조회 기간 자체에 24개월 경과일 포함(2024-12-01~2025-01-31, MONTH 2개 버킷)
        UsageStatisticsResult currentExpired = getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                .startDate("2024-12-01")
                .endDate("2025-01-31")
                .unit("MONTH")
                .tenantId("001")
                .build());

        assertThat(currentExpired.getSummary().getRentalCount()).isEqualTo(7L);
        assertThat(currentExpired.getSummary().getUniqueUsers()).isNull();
        assertThat(currentExpired.getSummary().getUniqueUsersUnavailableReason())
                .isEqualTo("RETENTION_EXPIRED");
        assertThat(currentExpired.getSummary().getUniqueUsersChangeUnavailableReason())
                .isEqualTo("RETENTION_EXPIRED");

        // 12월 버킷은 경과(null), 1월 버킷은 유효(2명)
        assertThat(currentExpired.getTrend()).hasSize(2);
        assertThat(currentExpired.getTrend().get(0).getUniqueUsers()).isNull();
        assertThat(currentExpired.getTrend().get(0).getUniqueUsersUnavailableReason())
                .isEqualTo("RETENTION_EXPIRED");
        assertThat(currentExpired.getTrend().get(1).getUniqueUsers()).isEqualTo(2L);
        assertThat(currentExpired.getTrend().get(1).getUniqueUsersUnavailableReason())
                .isNull();
    }

    @Test
    @DisplayName("F-STT-01, R-STT-03 주(WEEK) 단위 조회는 ISO 월~일 구간별 대여 건수와 중복 제거 실이용자 수를 정확히 집계한다")
    void aggregatesWeeklyTrendWithIsoWeekDeduplication() {
        // 2026-12-10(목)~2026-12-19(토) -> 주 2개: [12-10~12-13], [12-14~12-19]
        registerAndActivate("001", "서울특별시", false);
        ride("001", "001-w1", "U1", "2026-12-10T01:00:00Z");
        ride("001", "001-w2", "U1", "2026-12-13T01:00:00Z");
        ride("001", "001-w3", "U2", "2026-12-13T02:00:00Z");
        ride("001", "001-w4", "U1", "2026-12-14T01:00:00Z");
        ride("001", "001-w5", "U3", "2026-12-19T01:00:00Z");

        UsageStatisticsResult weekly = getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                .startDate("2026-12-10")
                .endDate("2026-12-19")
                .unit("WEEK")
                .tenantId("001")
                .build());

        assertThat(weekly.getSummary().getRentalCount()).isEqualTo(5L);
        assertThat(weekly.getSummary().getUniqueUsers()).isEqualTo(3L);
        assertThat(weekly.getTrend()).hasSize(2);
        assertThat(weekly.getTrend().get(0).getBucketStartDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(weekly.getTrend().get(0).getBucketEndDate()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(weekly.getTrend().get(0).getRentalCount()).isEqualTo(3L);
        assertThat(weekly.getTrend().get(0).getUniqueUsers()).isEqualTo(2L);
        assertThat(weekly.getTrend().get(1).getBucketStartDate()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(weekly.getTrend().get(1).getBucketEndDate()).isEqualTo(LocalDate.of(2026, 12, 19));
        assertThat(weekly.getTrend().get(1).getRentalCount()).isEqualTo(2L);
        assertThat(weekly.getTrend().get(1).getUniqueUsers()).isEqualTo(2L);
    }

    @Test
    @DisplayName("API-STT-01 잘못된 지자체 번호 형식은 STT_INVALID_INPUT으로 거절한다")
    void rejectsInvalidTenantIdFormat() {
        assertThatThrownBy(() -> getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                        .period("1M")
                        .unit("MONTH")
                        .tenantId("12")
                        .build()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_INPUT);
    }

    @Test
    @DisplayName("F-STT-01 동시성(PR #464): 이용 현황 조회는 REPEATABLE_READ 스냅샷으로 대여 건수와 실이용자 수를 한 시점으로 일치시켜 반환한다")
    void readsConsistentSnapshotUnderRepeatableReadDuringConcurrentRideReflections() throws Exception {
        var method = GetUsageStatistics.class.getMethod("execute", GetUsageStatisticsCommand.class);
        var txAnnotation = method.getAnnotation(Transactional.class);
        assertThat(txAnnotation).isNotNull();
        assertThat(txAnnotation.readOnly()).isTrue();
        assertThat(txAnnotation.isolation()).isEqualTo(Isolation.REPEATABLE_READ);

        registerAndActivate("001", "서울특별시", false);

        var done = new AtomicBoolean(false);
        var errors = new CopyOnWriteArrayList<Throwable>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var writer = pool.submit(() -> {
                int seq = 0;
                while (!done.get() && seq < 100) {
                    seq++;
                    ride("001", "001-rr-" + seq, "U-RR-" + seq, "2026-12-19T01:00:00Z");
                }
            });
            var reader = pool.submit(() -> {
                try {
                    for (int i = 0; i < 25; i++) {
                        UsageStatisticsResult result = getUsageStatistics.execute(GetUsageStatisticsCommand.builder()
                                .startDate("2026-12-19")
                                .endDate("2026-12-19")
                                .unit("DAY")
                                .build());
                        long rentalCount = result.getSummary().getRentalCount();
                        Long uniqueUsers = result.getSummary().getUniqueUsers();
                        assertThat(uniqueUsers).isNotNull().isEqualTo(rentalCount);
                        assertThat(result.getTrend()).hasSize(1);
                        assertThat(result.getTrend().get(0).getRentalCount()).isEqualTo(rentalCount);
                        assertThat(result.getTrend().get(0).getUniqueUsers()).isEqualTo(rentalCount);
                        assertThat(result.getTenants()).hasSize(1);
                        assertThat(result.getTenants().get(0).getRentalCount()).isEqualTo(rentalCount);
                        assertThat(result.getTenants().get(0).getUniqueUsers()).isEqualTo(rentalCount);
                    }
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    done.set(true);
                }
            });
            reader.get();
            writer.get();
        }
        assertThat(errors).isEmpty();
    }

    private void registerAndActivate(String tenantId, String name, boolean endAfter) {
        reflectTenantCreated.execute(ReflectTenantCreatedCommand.builder()
                .tenantId(tenantId)
                .tenantName(name)
                .infoChangeNo(1)
                .operationStatus(TenantStatus.REGISTERED)
                .appliedNo(1)
                .latestChangeNo(1)
                .appliedAt(Instant.parse("2026-10-01T00:00:00Z"))
                .build());
        reflectTenantStatusChanged.execute(ReflectTenantStatusChangedCommand.builder()
                .tenantId(tenantId)
                .changeType("APPLY")
                .changeNo(2)
                .appliedNo(2)
                .previousAppliedNo(1L)
                .operationStatus(TenantStatus.ACTIVE)
                .appliedAt(Instant.parse("2026-10-02T00:00:00Z"))
                .build());
        if (endAfter) {
            reflectTenantStatusChanged.execute(ReflectTenantStatusChangedCommand.builder()
                    .tenantId(tenantId)
                    .changeType("APPLY")
                    .changeNo(3)
                    .appliedNo(3)
                    .previousAppliedNo(2L)
                    .operationStatus(TenantStatus.ENDED)
                    .appliedAt(Instant.parse("2026-12-19T00:00:00Z"))
                    .build());
        }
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
