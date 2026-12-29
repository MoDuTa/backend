package com.moduta.mileage.application.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.mileage.application.withdrawal.ExpireWithdrawnMileage;
import com.moduta.mileage.domain.MileageErrorCode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class WithdrawalAndMigrationIntegrationTest {

    private static final String MIGRATIONS_URL = "/internal/mileage/migrations";
    private static final String QUERY_URL = "/internal/mileage/migration-result-queries";
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    ExpireWithdrawnMileage expireWithdrawnMileage;

    @Autowired
    StoreMigratedMileage storeMigratedMileage;

    @Autowired
    AdjustMigratedMileage adjustMigratedMileage;

    private String storeBody(
            String reqId, String tenantId, String userId, String walletId, String sourceAmount, String walletUnit) {
        return """
                {
                  "requestId": "%s",
                  "tenantId": "%s",
                  "legacyOrgId": "SEOUL_FACILITIES",
                  "sourceSystemId": "TTAREUNGI",
                  "closureRef": "cls-1",
                  "closureConfirmedAt": "2026-12-18T00:00:00+09:00",
                  "sourceVersion": "2026-12-18-01",
                  "versionNo": 0,
                  "migrationRef": "mig-ref-1",
                  "userId": "%s",
                  "accountRequestId": "acc-req-1",
                  "sourceRecordId": "PT-%s",
                  "walletId": "%s",
                  "walletSeq": null,
                  "walletUnit": "%s",
                  "sourceAmount": "%s",
                  "originalExpiry": "적립 후 2년"
                }
                """.formatted(reqId, tenantId, userId, walletId, walletId, walletUnit, sourceAmount);
    }

    @Test
    @DisplayName("F-MIL-09 기본 흐름·D-MIL-43: 탈퇴 확정 시 적립/이관 분리 소멸, 지자체 비율 배분(끝수 최근 기록), 보류 정정 거절 마감")
    void expiresEarnedAndMigratedSeparatelyAndRejectsHeldAdjustments() throws Exception {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009001";
        Instant now = databaseTime.now();

        // 이관 2건 저장: 001(300P), 002(700P) → 총 이관 1000P
        MvcResult r1 = mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("req-w-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("req-w-1", "001", userId, "W-W1", "300", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("STORED"))
                .andReturn();
        String m1 = json.readTree(r1.getResponse().getContentAsString())
                .path("data")
                .path("migrationId")
                .asString();

        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("002"))
                                .idempotencyKey("req-w-2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("req-w-2", "002", userId, "W-W2", "700", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("STORED"));

        // 적립 잔액 1000(보류 300), 이관 잔액 500(보류 200) → 소멸 대상: 적립 700, 이관 300
        jdbc.sql("""
                        UPDATE mileage_account
                        SET earned_balance = 1000, held_earned = 300,
                            migrated_balance = 500, held_migrated = 200
                        WHERE user_id = :uid
                        """).param("uid", userId).update();

        // 이관 감액 보류(HELD) 1건 생성: 300P -> 0P (-300P 필요, 가용 이관 300P이므로 350P 부족하게 300->0 테스트 대신 held=450으로 1건 보류)
        jdbc.sql("UPDATE mileage_account SET held_migrated = 450 WHERE user_id = :uid")
                .param("uid", userId)
                .update();
        mvc.perform(post(MIGRATIONS_URL + "/" + m1 + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-w-held"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-w-held",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 1,
                                  "sourceVersion": "2026-12-19-01",
                                  "finalAmount": "100",
                                  "walletUnit": "POINT",
                                  "reason": "감액 보류"
                                }
                                """.formatted(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("HELD"));

        // 보류 이관 200으로 복원 → 가용 이관 300(300/1000=30% → 90P, 700/1000=70% → 210P)
        jdbc.sql("UPDATE mileage_account SET held_migrated = 200 WHERE user_id = :uid")
                .param("uid", userId)
                .update();

        Instant confirmedAt = now;
        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, confirmedAt));
        // 중복 EV-ACC-04 재수신 멱등성
        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, confirmedAt));

        // 1) 계정: 보류분만 남고 탈퇴 표시
        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :uid")
                        .param("uid", userId)
                        .query(Long.class)
                        .single())
                .isEqualTo(300L);
        assertThat(jdbc.sql("SELECT migrated_balance FROM mileage_account WHERE user_id = :uid")
                        .param("uid", userId)
                        .query(Long.class)
                        .single())
                .isEqualTo(200L);
        assertThat(jdbc.sql("SELECT is_withdrawn FROM mileage_account WHERE user_id = :uid")
                        .param("uid", userId)
                        .query(Boolean.class)
                        .single())
                .isTrue();

        // 2) 소멸 원장 1건 (-1000, earned=-700, migrated=-300)
        assertThat(jdbc.sql("SELECT amount FROM mileage_ledger WHERE user_id = :uid AND expire_cause = 'WITHDRAWAL'")
                        .param("uid", userId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(-1000);

        // 3) 회계연도 적립 소멸 누계: 적립분 700P만 반영(이관 300P 제외)
        int fiscalYear = confirmedAt.atOffset(KST).getYear();
        assertThat(jdbc.sql("SELECT expired_earned_total FROM annual_budget WHERE fiscal_year = :y")
                        .param("y", fiscalYear)
                        .query(Long.class)
                        .single())
                .isEqualTo(700L);

        // 4) 지자체별 이관 소멸 누계(D-MIL-43): 001=90, 002=210
        assertThat(jdbc.sql("SELECT expired_total FROM migration_tenant_total WHERE tenant_id = '001'")
                        .query(Long.class)
                        .single())
                .isEqualTo(90L);
        assertThat(jdbc.sql("SELECT expired_total FROM migration_tenant_total WHERE tenant_id = '002'")
                        .query(Long.class)
                        .single())
                .isEqualTo(210L);

        // 5) HELD 정정이 REJECTED/WITHDRAWN으로 마감됨
        assertThat(jdbc.sql("SELECT outcome FROM migration_adjustment WHERE request_id = 'adj-w-held'")
                        .query(String.class)
                        .single())
                .isEqualTo("REJECTED");
        assertThat(jdbc.sql("SELECT reject_reason FROM migration_adjustment WHERE request_id = 'adj-w-held'")
                        .query(String.class)
                        .single())
                .isEqualTo("WITHDRAWN");
    }

    @Test
    @DisplayName("F-MIL-09 E1: 잔액 0P 회원 탈퇴 시 소멸 원장 없이 탈퇴 표시만 저장한다")
    void handlesZeroBalanceWithdrawalWithoutExpireLedger() {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009002";
        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, databaseTime.now()));

        assertThat(jdbc.sql("SELECT is_withdrawn FROM mileage_account WHERE user_id = :uid")
                        .param("uid", userId)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE user_id = :uid")
                        .param("uid", userId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(0);
    }

    @Test
    @DisplayName("API-MIL-12: 신규 저장(V1 버림)·재시도 불변·충돌 409·LINKED·ORIGIN_CONFLICT·0P E3·탈퇴 거절 E1·입력/권한 오류")
    void storesMigrationsWithDeduplicationAndValidation() throws Exception {
        String user1 = "0193d4e7-1da0-7fa4-a501-000000009011";
        String user2 = "0193d4e7-1da0-7fa4-a501-000000009012";

        // 1) 신규 저장: 400.5 -> 400P
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-1", "001", user1, "W-100", "400.5", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("STORED"))
                .andExpect(jsonPath("$.data.initialPoints").value(400))
                .andExpect(jsonPath("$.data.conversionRule").value("V1"))
                .andExpect(jsonPath("$.data.availableBefore").value("0"))
                .andExpect(jsonPath("$.data.availableAfter").value("400"));

        // 잔액이 바뀐 뒤 같은 requestId·같은 내용 재요청 → 최초 값 불변 반환(E4)
        jdbc.sql("UPDATE mileage_account SET migrated_balance = 100 WHERE user_id = :uid")
                .param("uid", user1)
                .update();
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-1", "001", user1, "W-100", "400.5", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("STORED"))
                .andExpect(jsonPath("$.data.availableAfter").value("400"));

        // 2) 같은 requestId·다른 내용 → 409 MIL_MIGRATION_REQUEST_CONFLICT
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-1", "001", user1, "W-100", "500", "POINT")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_MIGRATION_REQUEST_CONFLICT"));

        // 3) 다른 requestId·다른 tenantId(재참여)·같은 원본·같은 소유자/내용 → LINKED
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("002"))
                                .idempotencyKey("mreq-2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-2", "002", user1, "W-100", "400.5", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("LINKED"))
                .andExpect(jsonPath("$.data.firstRequestId").value("mreq-1"));

        // 4) 다른 requestId·같은 원본·다른 소유자 → 200 REJECTED/ORIGIN_CONFLICT (타인 정보 미노출)
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-3"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-3", "001", user2, "W-100", "400.5", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReason").value("ORIGIN_CONFLICT"))
                .andExpect(jsonPath("$.data.migrationId").isEmpty())
                .andExpect(jsonPath("$.data.userId").isEmpty());

        // 5) E3: 0.9 POINT -> 0P 저장(원장 미생성)
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-zero"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-zero", "001", user2, "W-ZERO", "0.9", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("STORED"))
                .andExpect(jsonPath("$.data.initialPoints").value(0));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE user_id = :uid")
                        .param("uid", user2)
                        .query(Integer.class)
                        .single())
                .isEqualTo(0);

        // 6) E1: 탈퇴 확정 회원 신규 저장 -> REJECTED/WITHDRAWN
        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(user2, databaseTime.now()));
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-wd"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-wd", "001", user2, "W-WD", "100", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReason").value("WITHDRAWN"));

        // 7) 입력·권한 오류: 미지원 단위(400), Idempotency-Key 불일치(400), X-Tenant-ID 불일치(403)
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-bad-unit"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-bad-unit", "001", user1, "W-U", "100", "MILE")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_MIGRATION_INPUT_INVALID"));

        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("wrong-key"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-k", "001", user1, "W-K", "100", "POINT")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_IDEMPOTENCY_KEY_MISMATCH"));

        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("002"))
                                .idempotencyKey("mreq-t"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-t", "001", user1, "W-T", "100", "POINT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));
    }

    @Test
    @DisplayName("API-MIL-13·14: 감액·증액·0P·잔액 부족 HELD·재심사·LINKED·버전 역전/충돌 및 integration·tenant 결과 조회")
    void adjustsMigrationsAndQueriesResults() throws Exception {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009021";

        MvcResult storeRes = mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-a1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-a1", "001", userId, "W-ADJ-1", "400", "POINT")))
                .andExpect(status().isOk())
                .andReturn();
        String migrationId = json.readTree(storeRes.getResponse().getContentAsString())
                .path("data")
                .path("migrationId")
                .asString();

        // 1) 감액 400 -> 350 (-50P)
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-1",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 1,
                                  "sourceVersion": "v1",
                                  "finalAmount": "350",
                                  "walletUnit": "POINT",
                                  "reason": "감액"
                                }
                                """.formatted(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("APPLIED"))
                .andExpect(jsonPath("$.data.diffPoints").value(-50))
                .andExpect(jsonPath("$.data.availableBefore").value("400"))
                .andExpect(jsonPath("$.data.availableAfter").value("350"));

        // 2) 증액 350 -> 420 (+70P)
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-2",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 2,
                                  "sourceVersion": "v2",
                                  "finalAmount": "420",
                                  "walletUnit": "POINT",
                                  "reason": "증액"
                                }
                                """.formatted(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("APPLIED"))
                .andExpect(jsonPath("$.data.diffPoints").value(70))
                .andExpect(jsonPath("$.data.availableAfter").value("420"));

        // 3) 적립 잔액 1000P가 있어도 이관 가용 잔액이 100P뿐이면 -320P 감액은 HELD(E5)
        jdbc.sql("UPDATE mileage_account SET earned_balance = 1000, migrated_balance = 100 WHERE user_id = :uid")
                .param("uid", userId)
                .update();
        String heldBody = """
                {
                  "requestId": "adj-3",
                  "tenantId": "001",
                  "legacyOrgId": "SEOUL_FACILITIES",
                  "userId": "%s",
                  "versionNo": 3,
                  "sourceVersion": "v3",
                  "finalAmount": "100",
                  "walletUnit": "POINT",
                  "reason": "잔액 부족 감액"
                }
                """.formatted(userId);
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-3"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(heldBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("HELD"))
                .andExpect(jsonPath("$.data.migratedAvailable").value("100"))
                .andExpect(jsonPath("$.data.decidedAt").isEmpty());

        // 4) 다른 번호로 같은 버전·같은 내용 → LINKED
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-3-link"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(heldBody.replace("adj-3", "adj-3-link")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("LINKED"))
                .andExpect(jsonPath("$.data.linkedRequestId").value("adj-3"))
                .andExpect(jsonPath("$.data.linkedOutcome").value("HELD"));

        // 5) 버전 역전(versionNo=2 < receivedVersion=3) → REJECTED/STALE_VERSION
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-stale"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-stale",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 2,
                                  "sourceVersion": "v2-old",
                                  "finalAmount": "300",
                                  "walletUnit": "POINT",
                                  "reason": "지연"
                                }
                                """.formatted(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReason").value("STALE_VERSION"));

        // 6) 같은 버전 다른 내용 → REJECTED/VERSION_CONFLICT
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-conflict"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-conflict",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 3,
                                  "sourceVersion": "v3",
                                  "finalAmount": "150",
                                  "walletUnit": "POINT",
                                  "reason": "다른 금액"
                                }
                                """.formatted(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReason").value("VERSION_CONFLICT"));

        // 7) 이관 잔액 확보 후 동일 번호(adj-3) 재심사 → HELD에서 APPLIED로 전환
        jdbc.sql("UPDATE mileage_account SET migrated_balance = 400 WHERE user_id = :uid")
                .param("uid", userId)
                .update();
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-3"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(heldBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("APPLIED"))
                .andExpect(jsonPath("$.data.diffPoints").value(-320));

        // 7-1) 차액 0P 정정(100 -> 100.4 -> 100P, diffPoints=0, 원장 미생성)
        int ledgerCountBeforeZero = jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE user_id = :uid")
                .param("uid", userId)
                .query(Integer.class)
                .single();
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-zero"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-zero",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 4,
                                  "sourceVersion": "v4",
                                  "finalAmount": "100.4",
                                  "walletUnit": "POINT",
                                  "reason": "차액 0P 정정"
                                }
                                """.formatted(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("APPLIED"))
                .andExpect(jsonPath("$.data.diffPoints").value(0));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE user_id = :uid")
                        .param("uid", userId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(ledgerCountBeforeZero);

        // 7-2) E2: 같은 requestId 다른 내용 재요청 → 409 MIL_MIGRATION_REQUEST_CONFLICT
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-1",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 1,
                                  "sourceVersion": "v1",
                                  "finalAmount": "300",
                                  "walletUnit": "POINT",
                                  "reason": "다른 금액"
                                }
                                """.formatted(userId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_MIGRATION_REQUEST_CONFLICT"));

        // 7-3) E2: 없는 migrationId 또는 소유자 불일치 → 404 MIL_MIGRATION_NOT_FOUND
        String missingMigId = "0193d4e7-1da0-7fa4-a501-999999999999";
        mvc.perform(post(MIGRATIONS_URL + "/" + missingMigId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-notfound-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-notfound-1",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 5,
                                  "sourceVersion": "v5",
                                  "finalAmount": "120",
                                  "walletUnit": "POINT",
                                  "reason": "없는 대상"
                                }
                                """.formatted(userId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MIL_MIGRATION_NOT_FOUND"));

        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-notfound-2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-notfound-2",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "0193d4e7-1da0-7fa4-a501-000000009999",
                                  "versionNo": 5,
                                  "sourceVersion": "v5",
                                  "finalAmount": "120",
                                  "walletUnit": "POINT",
                                  "reason": "타인 소유자"
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MIL_MIGRATION_NOT_FOUND"));

        // 7-4) E1: 탈퇴 확정 회원 신규 정정 요청 → 200 REJECTED/WITHDRAWN
        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, databaseTime.now()));
        mvc.perform(post(MIGRATIONS_URL + "/" + migrationId + "/adjustments")
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("adj-after-wd"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "adj-after-wd",
                                  "tenantId": "001",
                                  "legacyOrgId": "SEOUL_FACILITIES",
                                  "userId": "%s",
                                  "versionNo": 5,
                                  "sourceVersion": "v5",
                                  "finalAmount": "150",
                                  "walletUnit": "POINT",
                                  "reason": "탈퇴 후 정정"
                                }
                                """.formatted(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReason").value("WITHDRAWN"));

        // 8) API-MIL-14: tenant 호출자로 ADJUSTMENT 결과 조회(LINKED 번호도 APPLIED 결과 반환)
        mvc.perform(post(QUERY_URL)
                        .with(TrustedRequests.fromService(ServiceModule.TENANT).tenant(new TenantId("001")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "001",
                                  "requestType": "ADJUSTMENT",
                                  "requestIds": ["adj-1", "adj-3-link", "adj-stale", "adj-after-wd", "adj-missing"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestType").value("ADJUSTMENT"))
                .andExpect(jsonPath("$.data.results[0].result").value("APPLIED"))
                .andExpect(jsonPath("$.data.results[1].result").value("APPLIED"))
                .andExpect(jsonPath("$.data.results[1].linkedRequestId").value("adj-3"))
                .andExpect(jsonPath("$.data.results[2].result").value("REJECTED"))
                .andExpect(jsonPath("$.data.results[2].rejectReason").value("STALE_VERSION"))
                .andExpect(jsonPath("$.data.results[3].result").value("REJECTED"))
                .andExpect(jsonPath("$.data.results[3].rejectReason").value("WITHDRAWN"))
                .andExpect(jsonPath("$.data.results[4].result").value("NOT_FOUND"));

        // 8-1) API-MIL-14: MIGRATION 결과 조회(STORED, LINKED, REJECTED, NOT_FOUND 및 타 지자체 격리)
        String otherUser = "0193d4e7-1da0-7fa4-a501-000000009022";
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-a1-link"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-a1-link", "001", userId, "W-ADJ-1", "400", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("LINKED"));
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001"))
                                .idempotencyKey("mreq-a1-rej"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-a1-rej", "001", otherUser, "W-ADJ-1", "400", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"));
        mvc.perform(post(MIGRATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("002"))
                                .idempotencyKey("mreq-other-tenant"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(storeBody("mreq-other-tenant", "002", otherUser, "W-T002", "100", "POINT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("STORED"));

        mvc.perform(post(QUERY_URL)
                        .with(TrustedRequests.fromService(ServiceModule.INTEGRATION, new TenantId("001")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "001",
                                  "requestType": "MIGRATION",
                                  "requestIds": ["mreq-a1", "mreq-a1-link", "mreq-a1-rej", "mreq-other-tenant", "mreq-none"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestType").value("MIGRATION"))
                .andExpect(jsonPath("$.data.results[0].result").value("STORED"))
                .andExpect(jsonPath("$.data.results[1].result").value("STORED"))
                .andExpect(jsonPath("$.data.results[1].linkedRequestId").value("mreq-a1"))
                .andExpect(jsonPath("$.data.results[2].result").value("REJECTED"))
                .andExpect(jsonPath("$.data.results[2].rejectReason").value("ORIGIN_CONFLICT"))
                .andExpect(jsonPath("$.data.results[3].result").value("NOT_FOUND"))
                .andExpect(jsonPath("$.data.results[4].result").value("NOT_FOUND"));

        // 9) API-MIL-14 입력 검증(중복 번호 400) 및 권한(payment 403)
        mvc.perform(post(QUERY_URL)
                        .with(TrustedRequests.fromService(ServiceModule.TENANT).tenant(new TenantId("001")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","requestType":"MIGRATION","requestIds":["mreq-a1","mreq-a1"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_RESULT_QUERY_INVALID"));

        mvc.perform(post(QUERY_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).tenant(new TenantId("001")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","requestType":"MIGRATION","requestIds":["mreq-a1"]}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));
    }

    @Test
    @DisplayName("동시성: 서로 다른 회원이 같은 원본 지갑으로 동시 이관 저장 시 1건 STORED·1건 ORIGIN_CONFLICT, 탈퇴·이관 동시 직렬화")
    void serializesConcurrentOriginConflictAndWithdrawalRace() throws Exception {
        String userA = "0193d4e7-1da0-7fa4-a501-000000009031";
        String userB = "0193d4e7-1da0-7fa4-a501-000000009032";
        Instant confirmedAt = databaseTime.now();

        // 1) 서로 다른 회원이 같은 원본 지갑 동시 저장(uq_mig_origin 경합)
        List<ConcurrentCalls.Outcome<StoreMigratedMileage.Result>> originOutcomes = ConcurrentCalls.together(
                () -> storeMigratedMileage.execute(
                        "001",
                        "conc-req-a",
                        new StoreMigratedMileage.Command(
                                "conc-req-a",
                                "001",
                                "SEOUL_FACILITIES",
                                "TTAREUNGI",
                                "cls-c",
                                confirmedAt,
                                "v0",
                                0L,
                                "mig-c",
                                userA,
                                "acc-a",
                                "rec-c",
                                "W-CONC-1",
                                null,
                                "POINT",
                                "200",
                                null)),
                () -> storeMigratedMileage.execute(
                        "001",
                        "conc-req-b",
                        new StoreMigratedMileage.Command(
                                "conc-req-b",
                                "001",
                                "SEOUL_FACILITIES",
                                "TTAREUNGI",
                                "cls-c",
                                confirmedAt,
                                "v0",
                                0L,
                                "mig-c",
                                userB,
                                "acc-b",
                                "rec-c",
                                "W-CONC-1",
                                null,
                                "POINT",
                                "200",
                                null)));

        assertThat(originOutcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        List<String> outcomes =
                originOutcomes.stream().map(o -> o.value().outcome()).sorted().toList();
        assertThat(outcomes).containsExactly("REJECTED", "STORED");

        // 2) 동일 회원의 이관 저장과 탈퇴 확정 동시 실행(교착 없이 직렬화, 최종 잔액 0)
        String raceUser = "0193d4e7-1da0-7fa4-a501-000000009033";
        List<Outcome<String>> raceOutcomes = ConcurrentCalls.together(
                () -> {
                    expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(raceUser, confirmedAt));
                    return "WITHDRAWN";
                },
                () -> storeMigratedMileage
                        .execute(
                                "001",
                                "conc-race-1",
                                new StoreMigratedMileage.Command(
                                        "conc-race-1",
                                        "001",
                                        "SEOUL_FACILITIES",
                                        "TTAREUNGI",
                                        "cls-r",
                                        confirmedAt,
                                        "v0",
                                        0L,
                                        "mig-r",
                                        raceUser,
                                        "acc-r",
                                        "rec-r",
                                        "W-RACE-1",
                                        null,
                                        "POINT",
                                        "300",
                                        null))
                        .outcome());

        assertThat(raceOutcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(raceOutcomes.get(0).value()).isEqualTo("WITHDRAWN");
        assertThat(raceOutcomes.get(1).value()).isIn("STORED", "REJECTED");

        assertThat(jdbc.sql("SELECT migrated_balance FROM mileage_account WHERE user_id = :uid")
                        .param("uid", raceUser)
                        .query(Long.class)
                        .single())
                .isEqualTo(0L);
        assertThat(jdbc.sql("SELECT is_withdrawn FROM mileage_account WHERE user_id = :uid")
                        .param("uid", raceUser)
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("API-MIL-13 LINKED 정정 대상이 탈퇴로 REJECTED(WITHDRAWN)되면 같은 LINKED 재요청도 rejectReason을 반환한다")
    void linkedAdjustmentReturnsTargetRejectReasonAfterWithdrawal() {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009041";
        Instant confirmedAt = Instant.parse("2026-07-01T00:00:00Z");

        var stored = storeMigratedMileage.execute(
                "001",
                "req-link-store-1",
                new StoreMigratedMileage.Command(
                        "req-link-store-1",
                        "001",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-l1",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-l1",
                        userId,
                        "acc-l1",
                        "rec-l1",
                        "W-LINK-1",
                        null,
                        "POINT",
                        "1000",
                        null));
        // 결제 보류 800P로 이관 가용 잔액을 200P로 만들어 감액 500P 정정이 HELD되도록 함
        jdbc.sql("UPDATE mileage_account SET held_migrated = 800 WHERE user_id = :uid")
                .param("uid", userId)
                .update();

        var held = adjustMigratedMileage.execute(
                "001",
                "adj-link-a",
                stored.migrationId(),
                new AdjustMigratedMileage.Command(
                        "adj-link-a", "001", "SEOUL_FACILITIES", userId, 1L, "v1", "500", "POINT", "감액"));
        assertThat(held.outcome()).isEqualTo("HELD");

        var linked = adjustMigratedMileage.execute(
                "001",
                "adj-link-b",
                stored.migrationId(),
                new AdjustMigratedMileage.Command(
                        "adj-link-b", "001", "SEOUL_FACILITIES", userId, 1L, "v1", "500", "POINT", "감액"));
        assertThat(linked.outcome()).isEqualTo("LINKED");
        assertThat(linked.linkedOutcome()).isEqualTo("HELD");
        assertThat(linked.rejectReason()).isNull();

        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, confirmedAt.plusSeconds(60)));

        var replayed = adjustMigratedMileage.execute(
                "001",
                "adj-link-b",
                stored.migrationId(),
                new AdjustMigratedMileage.Command(
                        "adj-link-b", "001", "SEOUL_FACILITIES", userId, 1L, "v1", "500", "POINT", "감액"));
        assertThat(replayed.outcome()).isEqualTo("LINKED");
        assertThat(replayed.linkedOutcome()).isEqualTo("REJECTED");
        assertThat(replayed.rejectReason()).isEqualTo("WITHDRAWN");
    }

    @Test
    @DisplayName("F-MIL-13 E2 큰 지수 금액 입력(1e2147483647)은 400 MIL_MIGRATION_INPUT_INVALID로 거절하고 0e2147483647은 0P로 허용한다")
    void rejectsHugeExponentAndAllowsZeroExponent() {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009042";
        Instant confirmedAt = Instant.parse("2026-07-02T00:00:00Z");

        assertThatThrownBy(() -> storeMigratedMileage.execute(
                        "001",
                        "req-huge-exp-1",
                        new StoreMigratedMileage.Command(
                                "req-huge-exp-1",
                                "001",
                                "SEOUL_FACILITIES",
                                "TTAREUNGI",
                                "cls-e1",
                                confirmedAt,
                                "v0",
                                0L,
                                "mig-e1",
                                userId,
                                "acc-e1",
                                "rec-e1",
                                "W-EXP-1",
                                null,
                                "POINT",
                                "1e2147483647",
                                null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(MileageErrorCode.MIL_MIGRATION_INPUT_INVALID);

        var zeroExp = storeMigratedMileage.execute(
                "001",
                "req-zero-exp-1",
                new StoreMigratedMileage.Command(
                        "req-zero-exp-1",
                        "001",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-e2",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-e2",
                        userId,
                        "acc-e2",
                        "rec-e2",
                        "W-EXP-2",
                        null,
                        "POINT",
                        "0e2147483647",
                        null));
        assertThat(zeroExp.outcome()).isEqualTo("STORED");
        assertThat(zeroExp.initialPoints()).isZero();
    }

    @Test
    @DisplayName("F-MIL-09 다중 지갑 누적 잔액이 Integer.MAX_VALUE를 넘어도 int 오버플로 없이 탈퇴 소멸 원장을 기록한다")
    void expiresCumulativeBalanceExceedingIntMax() {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009043";
        Instant confirmedAt = Instant.parse("2026-07-03T00:00:00Z");

        storeMigratedMileage.execute(
                "001",
                "req-big-1",
                new StoreMigratedMileage.Command(
                        "req-big-1",
                        "001",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-b1",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-b1",
                        userId,
                        "acc-b1",
                        "rec-b1",
                        "W-BIG-1",
                        null,
                        "POINT",
                        String.valueOf(Integer.MAX_VALUE),
                        null));
        storeMigratedMileage.execute(
                "001",
                "req-big-2",
                new StoreMigratedMileage.Command(
                        "req-big-2",
                        "001",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-b2",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-b2",
                        userId,
                        "acc-b2",
                        "rec-b2",
                        "W-BIG-2",
                        null,
                        "POINT",
                        "1",
                        null));

        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, confirmedAt.plusSeconds(10)));

        long expected = (long) Integer.MAX_VALUE + 1L;
        assertThat(jdbc.sql("SELECT amount FROM mileage_ledger WHERE user_id = :uid AND expire_cause = 'WITHDRAWAL'")
                        .param("uid", userId)
                        .query(Long.class)
                        .single())
                .isEqualTo(-expected);
        assertThat(jdbc.sql("SELECT is_withdrawn FROM mileage_account WHERE user_id = :uid")
                        .param("uid", userId)
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("F-MIL-09 세 지갑 대용량 누적(2*Integer.MAX_VALUE+6) 소멸 시 비율 계산에서 long 오버플로가 나지 않는다")
    void expiresThreeLargeWalletsWithoutLongOverflow() {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009044";
        Instant confirmedAt = Instant.parse("2026-07-04T00:00:00Z");

        storeMigratedMileage.execute(
                "001",
                "req-ovf-1",
                new StoreMigratedMileage.Command(
                        "req-ovf-1",
                        "001",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-o1",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-o1",
                        userId,
                        "acc-o1",
                        "rec-o1",
                        "W-OVF-1",
                        null,
                        "POINT",
                        String.valueOf(Integer.MAX_VALUE),
                        null));
        storeMigratedMileage.execute(
                "001",
                "req-ovf-2",
                new StoreMigratedMileage.Command(
                        "req-ovf-2",
                        "001",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-o2",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-o2",
                        userId,
                        "acc-o2",
                        "rec-o2",
                        "W-OVF-2",
                        null,
                        "POINT",
                        String.valueOf(Integer.MAX_VALUE),
                        null));
        storeMigratedMileage.execute(
                "002",
                "req-ovf-3",
                new StoreMigratedMileage.Command(
                        "req-ovf-3",
                        "002",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-o3",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-o3",
                        userId,
                        "acc-o3",
                        "rec-o3",
                        "W-OVF-3",
                        null,
                        "POINT",
                        "6",
                        null));

        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, confirmedAt.plusSeconds(10)));

        long expectedTotal = (long) Integer.MAX_VALUE * 2L + 6L;
        assertThat(jdbc.sql("SELECT amount FROM mileage_ledger WHERE user_id = :uid AND expire_cause = 'WITHDRAWAL'")
                        .param("uid", userId)
                        .query(Long.class)
                        .single())
                .isEqualTo(-expectedTotal);
        assertThat(jdbc.sql("SELECT expired_amount FROM migration WHERE user_id = :uid AND wallet_id = 'W-OVF-1'")
                        .param("uid", userId)
                        .query(Long.class)
                        .single())
                .isEqualTo(Integer.MAX_VALUE);
        assertThat(jdbc.sql("SELECT expired_amount FROM migration WHERE user_id = :uid AND wallet_id = 'W-OVF-2'")
                        .param("uid", userId)
                        .query(Long.class)
                        .single())
                .isEqualTo(Integer.MAX_VALUE);
        assertThat(jdbc.sql("SELECT expired_amount FROM migration WHERE user_id = :uid AND wallet_id = 'W-OVF-3'")
                        .param("uid", userId)
                        .query(Long.class)
                        .single())
                .isEqualTo(6L);
    }

    @Test
    @DisplayName("F-MIL-09 D-MIL-43 끝수 배분: 100P를 333:667로 나누면 1P 끝수가 가장 최근 저장 기록에 배분된다")
    void distributesRemainderToMostRecentPositiveMigration() {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009045";
        Instant confirmedAt = Instant.parse("2026-07-05T00:00:00Z");

        var older = storeMigratedMileage.execute(
                "001",
                "req-rem-1",
                new StoreMigratedMileage.Command(
                        "req-rem-1",
                        "001",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-r1",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-r1",
                        userId,
                        "acc-r1",
                        "rec-r1",
                        "W-REM-1",
                        null,
                        "POINT",
                        "667",
                        null));
        var newer = storeMigratedMileage.execute(
                "002",
                "req-rem-2",
                new StoreMigratedMileage.Command(
                        "req-rem-2",
                        "002",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-r2",
                        confirmedAt,
                        "v0",
                        0L,
                        "mig-r2",
                        userId,
                        "acc-r2",
                        "rec-r2",
                        "W-REM-2",
                        null,
                        "POINT",
                        "333",
                        null));

        // 저장 시각 순서를 명시적으로 고정해 newer가 가장 최근 저장 기록이 되도록 설정
        jdbc.sql("UPDATE migration SET stored_at = :t WHERE migration_id = :id")
                .param("t", java.sql.Timestamp.from(confirmedAt.minusSeconds(10)))
                .param("id", older.migrationId())
                .update();
        jdbc.sql("UPDATE migration SET stored_at = :t WHERE migration_id = :id")
                .param("t", java.sql.Timestamp.from(confirmedAt))
                .param("id", newer.migrationId())
                .update();

        // 이관 가용 잔액을 100P로 설정 → 667/1000=66P, 333/1000=33P, 끝수 1P는 newer(002)로 배분 → 66P / 34P
        jdbc.sql("UPDATE mileage_account SET migrated_balance = 100, held_migrated = 0 WHERE user_id = :uid")
                .param("uid", userId)
                .update();

        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, confirmedAt.plusSeconds(10)));

        assertThat(jdbc.sql("SELECT expired_amount FROM migration WHERE migration_id = :id")
                        .param("id", older.migrationId())
                        .query(Long.class)
                        .single())
                .isEqualTo(66L);
        assertThat(jdbc.sql("SELECT expired_amount FROM migration WHERE migration_id = :id")
                        .param("id", newer.migrationId())
                        .query(Long.class)
                        .single())
                .isEqualTo(34L);
    }

    @Test
    @DisplayName("F-MIL-09 E1: 잔액 0P이고 보류 정정이 남은 회원 탈퇴 시 원장 없이 보류 정정을 DB 현재 시각으로 WITHDRAWN 마감한다")
    void rejectsHeldAdjustmentOnZeroBalanceWithdrawalWithDbCurrentTime() {
        String userId = "0193d4e7-1da0-7fa4-a501-000000009046";
        Instant baseTime = databaseTime.now();

        var stored = storeMigratedMileage.execute(
                "001",
                "req-zheld-1",
                new StoreMigratedMileage.Command(
                        "req-zheld-1",
                        "001",
                        "SEOUL_FACILITIES",
                        "TTAREUNGI",
                        "cls-zh",
                        baseTime,
                        "v0",
                        0L,
                        "mig-zh",
                        userId,
                        "acc-zh",
                        "rec-zh",
                        "W-ZHELD-1",
                        null,
                        "POINT",
                        "500",
                        null));

        // 가용 이관 잔액을 0P로 만든 뒤 감액 정정 요청 → HELD 보류
        jdbc.sql("UPDATE mileage_account SET migrated_balance = 0, held_migrated = 0 WHERE user_id = :uid")
                .param("uid", userId)
                .update();
        var held = adjustMigratedMileage.execute(
                "001",
                "adj-zheld-1",
                stored.migrationId(),
                new AdjustMigratedMileage.Command(
                        "adj-zheld-1", "001", "SEOUL_FACILITIES", userId, 1L, "v1", "100", "POINT", "잔액 0P 보류"));
        assertThat(held.outcome()).isEqualTo("HELD");

        Instant createdAt = jdbc.sql("SELECT created_at FROM migration_adjustment WHERE request_id = 'adj-zheld-1'")
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();

        // 탈퇴 확정 시각이 보류 접수 시각보다 10초 빠르더라도 decided_at은 DB 현재 시각으로 기록되어야 한다
        expireWithdrawnMileage.execute(new ExpireWithdrawnMileage.Command(userId, createdAt.minusSeconds(10)));

        assertThat(jdbc.sql("SELECT is_withdrawn FROM mileage_account WHERE user_id = :uid")
                        .param("uid", userId)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE user_id = :uid AND expire_cause = 'WITHDRAWAL'")
                        .param("uid", userId)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT outcome FROM migration_adjustment WHERE request_id = 'adj-zheld-1'")
                        .query(String.class)
                        .single())
                .isEqualTo("REJECTED");
        assertThat(jdbc.sql("SELECT reject_reason FROM migration_adjustment WHERE request_id = 'adj-zheld-1'")
                        .query(String.class)
                        .single())
                .isEqualTo("WITHDRAWN");
        Instant decidedAt = jdbc.sql("SELECT decided_at FROM migration_adjustment WHERE request_id = 'adj-zheld-1'")
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
        assertThat(decidedAt).isAfterOrEqualTo(createdAt);
    }
}
