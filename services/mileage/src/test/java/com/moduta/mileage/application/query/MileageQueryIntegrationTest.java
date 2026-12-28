package com.moduta.mileage.application.query;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.mileage.application.earn.ProcessRideEndedEarn;
import com.moduta.mileage.application.earn.ProcessRideEndedEarn.Command;
import com.moduta.mileage.application.rule.SeedInitialPayoutRule;
import com.moduta.mileage.application.target.ApplyMileagePolicy;
import com.moduta.mileage.application.target.ApplyMileagePolicy.StationPolicyItem;
import com.moduta.mileage.application.target.ApplyTenantStatusChanged;
import com.moduta.mileage.domain.budget.AllocType;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
@Import(MileageQueryIntegrationTest.FixedNoonClockConfig.class)
class MileageQueryIntegrationTest {

    // KST 자정 경계 오실패 방지를 위해 KST 정오로 테스트 시계를 고정한다
    private static final MovableClock FIXED_CLOCK = MovableClock.at("2026-12-19T12:00:00");

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedNoonClockConfig {

        @Bean
        @Primary
        DatabaseTime fixedDatabaseTime() {
            return FIXED_CLOCK::instant;
        }
    }

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String CITIZEN_A = "0193d4e7-1da0-7fa4-a501-000000000301";
    private static final String CITIZEN_B = "0193d4e7-1da0-7fa4-a501-000000000302";
    private static final String LOCAL_ADMIN = "0193d4e7-1da0-7fa4-a501-000000000303";
    private static final String CENTRAL_ADMIN = "0193d4e7-1da0-7fa4-a501-000000000304";
    private static final String STATION_1 = "001-0193d4e7-1da0-7fa4-a501-000000000021";
    private static final String STATION_2 = "001-0193d4e7-1da0-7fa4-a501-000000000022";
    private static final String RENTAL_A = "001-0193d4e7-1da0-7fa4-a501-000000002001";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    SeedInitialPayoutRule seedInitialPayoutRule;

    @Autowired
    ApplyTenantStatusChanged applyTenantStatusChanged;

    @Autowired
    ApplyMileagePolicy applyMileagePolicy;

    @Autowired
    ProcessRideEndedEarn processRideEndedEarn;

    @Autowired
    TenantMonthBudgetRepository tenantMonthBudgetRepository;

    @BeforeEach
    void setUp() {
        seedInitialPayoutRule.execute();
    }

    private void seedSampleTargetAndEarn(Instant now) {
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        tenantMonthBudgetRepository.saveAndFlush(
                TenantMonthBudget.create(currentMonth, "001", 10_000L, AllocType.AUTO, 10, now));
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001",
                "APPLY",
                1L,
                1L,
                null,
                TenantStatus.ACTIVE,
                true,
                now.minusSeconds(7200),
                null,
                null,
                null,
                null));
        applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                1L,
                "pol-1",
                "v1",
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                now.plusSeconds(3600),
                List.of(new StationPolicyItem(STATION_1, true, new BigDecimal("100"), true, new BigDecimal("150")))));

        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_A,
                CITIZEN_A,
                now.minusSeconds(600),
                STATION_1,
                null,
                now.minusSeconds(10),
                STATION_1,
                "RETURNED",
                false,
                false));
    }

    @Test
    @DisplayName("API-MIL-06 내 마일리지 조회: 잔액·한도 요약, 커서 페이지네이션, 기간 역전 400 MIL_PERIOD_INVALID")
    void queriesMyMileageWithCursorAndPeriodValidation() throws Exception {
        Instant now = databaseTime.now();
        seedSampleTargetAndEarn(now);

        MvcResult firstPage = mvc.perform(get("/me/mileage")
                        .param("size", "1")
                        .with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, CITIZEN_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.availableBalance").value("250"))
                .andExpect(jsonPath("$.data.summary.totalBalance").value("250"))
                .andExpect(jsonPath("$.data.summary.heldAmount").value("0"))
                .andExpect(jsonPath("$.data.summary.todayEarned").value(250))
                .andExpect(jsonPath("$.data.summary.todayRemaining").value(350))
                .andExpect(jsonPath("$.data.entries.length()").value(1))
                .andExpect(jsonPath("$.page.nextCursor").isNotEmpty())
                .andExpect(jsonPath("$.page.size").value(1))
                .andReturn();

        String cursor = json.readTree(firstPage.getResponse().getContentAsString())
                .path("page")
                .path("nextCursor")
                .asString();

        mvc.perform(get("/me/mileage")
                        .param("size", "1")
                        .param("cursor", cursor)
                        .with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, CITIZEN_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.entries.length()").value(1))
                .andExpect(jsonPath("$.page.nextCursor").doesNotExist());

        // F-MIL-03 E1: 시작일 > 종료일 -> 400 MIL_PERIOD_INVALID
        mvc.perform(get("/me/mileage")
                        .param("from", "2026-12-20")
                        .param("to", "2026-12-10")
                        .with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, CITIZEN_A)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_PERIOD_INVALID"));
    }

    @Test
    @DisplayName("API-MIL-07 비로그인 공개 대여소 대상 조회: 순서 유지·중복 제거·미판정 NONE·검증 오류 400 MIL_STATION_LIST_INVALID")
    void queriesStationTargetsPublicly() throws Exception {
        Instant now = databaseTime.now();
        seedSampleTargetAndEarn(now);

        mvc.perform(post("/mileage/station-target-queries")
                        .with(TrustedRequests.fromGateway())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "001",
                                  "stationIds": ["%s", "%s", "%s"]
                                }
                                """.formatted(STATION_2, STATION_1, STATION_2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].stationId").value(STATION_2))
                .andExpect(jsonPath("$.data[0].targetType").value("NONE"))
                .andExpect(jsonPath("$.data[0].validFrom").doesNotExist())
                .andExpect(jsonPath("$.data[1].stationId").value(STATION_1))
                .andExpect(jsonPath("$.data[1].targetType").value("BOTH"))
                .andExpect(jsonPath("$.data[1].expectedRent").value(100))
                .andExpect(jsonPath("$.data[1].expectedReturn").value(150));

        // 다른 지자체 번호가 섞이면 400 MIL_STATION_LIST_INVALID
        mvc.perform(post("/mileage/station-target-queries")
                        .with(TrustedRequests.fromGateway())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "001",
                                  "stationIds": ["002-0193d4e7-1da0-7fa4-a501-000000000099"]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_STATION_LIST_INVALID"));
    }

    @Test
    @DisplayName("API-MIL-08 대여별 적립 내역 조회: 본인 RENT·RETURN 순, 타인 대여 빈 배열, 형식 오류 400")
    void queriesRentalEarnsForOwnerOnly() throws Exception {
        Instant now = databaseTime.now();
        seedSampleTargetAndEarn(now);

        mvc.perform(get("/me/mileage/rentals/{rentalId}", RENTAL_A)
                        .with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, CITIZEN_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rentalId").value(RENTAL_A))
                .andExpect(jsonPath("$.data.totalAmount").value(250))
                .andExpect(jsonPath("$.data.earns.length()").value(2))
                .andExpect(jsonPath("$.data.earns[0].earnSide").value("RENT"))
                .andExpect(jsonPath("$.data.earns[0].amount").value(100))
                .andExpect(jsonPath("$.data.earns[1].earnSide").value("RETURN"))
                .andExpect(jsonPath("$.data.earns[1].amount").value(150));

        // 타인은 빈 배열(존재 미노출)
        mvc.perform(get("/me/mileage/rentals/{rentalId}", RENTAL_A)
                        .with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, CITIZEN_B)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalAmount").value(0))
                .andExpect(jsonPath("$.data.earns").isEmpty());

        // 형식 오류 -> 400 MIL_INVALID_REQUEST
        mvc.perform(get("/me/mileage/rentals/bad-id")
                        .with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, CITIZEN_A)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("API-MIL-09·10 지자체·중앙 정책 효과 집계: 환불 초과 시 음수 usedTotal, 366일 초과 400 MIL_PERIOD_INVALID")
    void queriesAdminAndCentralPolicyEffectSummaries() throws Exception {
        Instant now = databaseTime.now();
        seedSampleTargetAndEarn(now);
        LocalDate today = now.atOffset(KST).toLocalDate();

        // 환불 복구(REFUND_RESTORE +400)로 인해 usedTotal이 음수(-400)가 되는 경우 검증
        jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, tenant_id, entry_type, amount, earned_delta, migrated_delta,
                            occurred_at, payment_id, refund_reason_id, refund_completed_at
                        )
                        VALUES (
                            '0193d4e7-1da0-7fa4-a501-000000009001', :u, '001', 'REFUND_RESTORE', 400, 400, 0,
                            :occ, '001-0193d4e7-1da0-7fa4-a501-000000008001', 'ref-1', :occ
                        )
                        """).param("u", CITIZEN_A).param("occ", Timestamp.from(now)).update();

        mvc.perform(get("/admin/mileage/summary")
                        .param("from", today.toString())
                        .param("to", today.toString())
                        .with(TrustedRequests.fromGateway()
                                .user(UserRole.TENANT_GENERAL, LOCAL_ADMIN)
                                .userTenant(new TenantId("001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.paidTotal").value("250"))
                .andExpect(jsonPath("$.data.usedTotal").value("-400"))
                .andExpect(jsonPath("$.data.rentEarnCount").value(1))
                .andExpect(jsonPath("$.data.returnEarnCount").value(1));

        mvc.perform(get("/central/mileage/summary")
                        .param("from", today.toString())
                        .param("to", today.toString())
                        .with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_GENERAL, CENTRAL_ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total.paidTotal").value("250"))
                .andExpect(jsonPath("$.data.total.usedTotal").value("-400"))
                .andExpect(jsonPath("$.data.tenants.length()").value(1))
                .andExpect(jsonPath("$.data.tenants[0].tenantId").value("001"));

        // 366일 초과 -> 400 MIL_PERIOD_INVALID
        mvc.perform(get("/central/mileage/summary")
                        .param("from", "2025-01-01")
                        .param("to", "2026-01-02")
                        .with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_GENERAL, CENTRAL_ADMIN)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_PERIOD_INVALID"));

        // 확장 연도(+999999999-12-31) -> 400 MIL_INVALID_REQUEST (500 DateTimeException 방지)
        mvc.perform(get("/central/mileage/summary")
                        .param("from", "+999999999-12-31")
                        .param("to", "+999999999-12-31")
                        .with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_GENERAL, CENTRAL_ADMIN)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_INVALID_REQUEST"));
    }
}
