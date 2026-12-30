package com.moduta.mileage.application.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.mileage.application.port.PaymentPort;
import com.moduta.mileage.application.port.PaymentPort.DailyRefundItem;
import com.moduta.mileage.application.port.PaymentPort.DailyRefundPage;
import com.moduta.mileage.application.port.PaymentPort.DailyRefundSummary;
import com.moduta.mileage.application.port.PaymentPort.PaymentStatusItem;
import com.moduta.mileage.application.rule.SeedInitialPayoutRule;
import com.moduta.mileage.domain.payment.PaymentHoldRepository;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.MileageAccountRow;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class PaymentHoldAndRefundIntegrationTest {

    private static final String RESERVATIONS_URL = "/internal/mileage/reservations";
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String USER_1 = "0193d4e7-1da0-7fa4-a501-000000000401";
    private static final String PAY_1 = "001-0193d4e7-1da0-7fa4-a501-000000005001";
    private static final String PAY_2 = "001-0193d4e7-1da0-7fa4-a501-000000005002";
    private static final String PAY_3 = "002-0193d4e7-1da0-7fa4-a501-000000005003";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    SeedInitialPayoutRule seedInitialPayoutRule;

    @Autowired
    ReservePaymentMileage reservePaymentMileage;

    @Autowired
    ClosePaymentMileage closePaymentMileage;

    @Autowired
    RestoreRefundMileage restoreRefundMileage;

    @Autowired
    ReconcileOpenPaymentHolds reconcileOpenPaymentHolds;

    @Autowired
    ReconcileDailyRefunds reconcileDailyRefunds;

    @Autowired
    PaymentHoldRepository paymentHoldRepository;

    @MockitoBean
    PaymentPort paymentPort;

    @BeforeEach
    void setUp() {
        seedInitialPayoutRule.execute();
    }

    private void seedAccount(String userId, long earned, long migrated, boolean withdrawn, Instant now) {
        jdbc.sql("""
                        INSERT INTO mileage_account (
                            user_id, earned_balance, migrated_balance, held_earned, held_migrated,
                            is_withdrawn, withdrawn_at
                        )
                        VALUES (:u, :e, :m, 0, 0, :w, :wa)
                        """)
                .param("u", userId)
                .param("e", earned)
                .param("m", migrated)
                .param("w", withdrawn)
                .param("wa", withdrawn ? Timestamp.from(now.minusSeconds(60)) : null)
                .update();
    }

    private void seedMigration(String migrationId, String userId, String tenantId, int points, Instant storedAt) {
        jdbc.sql("""
                        INSERT INTO migration (
                            migration_id, first_request_id, user_id, account_request_id, tenant_id,
                            legacy_org_id, source_system_id, wallet_id, wallet_seq, wallet_unit,
                            source_record_id, migration_ref, closure_ref, closure_confirmed_at,
                            source_version, version_no, content_hash, source_amount, conversion_rule,
                            initial_points, current_points, applied_version, received_version,
                            status, stored_at, available_before, available_after, held_at_store, expired_amount
                        )
                        VALUES (
                            :mid, :mid, :u, 'acc-req-1', :tid,
                            'SEOUL', 'SYS1', :mid, '', 'POINT',
                            :mid, 'mig-ref', 'cls-ref', :st,
                            'v1', 0, repeat('a', 64), :pts, 'V1',
                            :pts, :pts, 0, 0,
                            'AVAILABLE', :st, 0, :pts, 0, 0
                        )
                        """)
                .param("mid", migrationId)
                .param("u", userId)
                .param("tid", tenantId)
                .param("pts", points)
                .param("st", Timestamp.from(storedAt))
                .update();
    }

    @Test
    @DisplayName("F-MIL-07 정상 흐름: 이관 먼저 보류 → 성공 확정(USE) → 부분환불 2회(적립 먼저, 다음 이관 복구)")
    void reserveConfirmAndPartialRefundsRespectSplitOrder() throws Exception {
        Instant now = databaseTime.now();
        seedAccount(USER_1, 700L, 300L, false, now);

        // 1. API-MIL-11 보류 500P -> 이관 300 + 적립 200
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_1 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "paymentId": "%s",
                                  "requestSeq": 1,
                                  "userId": "%s",
                                  "tenantId": "001",
                                  "amount": 500
                                }
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentId").value(PAY_1))
                .andExpect(jsonPath("$.data.requestSeq").value(1))
                .andExpect(jsonPath("$.data.status").value("HELD"))
                .andExpect(jsonPath("$.data.amount").value(500));

        // 동일 차수 재호출(멱등) -> 200 HELD
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_1 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "paymentId": "%s",
                                  "requestSeq": 1,
                                  "userId": "%s",
                                  "tenantId": "001",
                                  "amount": 500
                                }
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("HELD"));

        // 2. EV-PAY-01 SUCCEEDED -> 사용 확정 (적립 500, 이관 0 남음)
        closePaymentMileage.execute(
                new ClosePaymentMileage.Command(PAY_1, USER_1, "001", "SUCCEEDED", now, 1L, "EVENT"));

        MileageAccountRow afterUse = jdbc.sql(
                        "SELECT user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn FROM mileage_account WHERE user_id = :u")
                .param("u", USER_1)
                .query((rs, i) -> new MileageAccountRow(
                        rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getBoolean(6)))
                .single();
        assertThat(afterUse.earnedBalance()).isEqualTo(500L);
        assertThat(afterUse.migratedBalance()).isEqualTo(0L);
        assertThat(afterUse.heldEarned()).isZero();
        assertThat(afterUse.heldMigrated()).isZero();

        // 3. EV-PAY-02 부분환불 300P -> 적립 먼저 200P, 이관 100P 복구
        restoreRefundMileage.execute(new RestoreRefundMileage.Command(PAY_1, "ref-1", USER_1, "001", 300, now));
        // 4. EV-PAY-02 추가 부분환불 200P -> 적립 한도 이미 소진, 전액 이관 200P 복구
        restoreRefundMileage.execute(new RestoreRefundMileage.Command(PAY_1, "ref-2", USER_1, "001", 200, now));

        MileageAccountRow afterRefund = jdbc.sql(
                        "SELECT user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn FROM mileage_account WHERE user_id = :u")
                .param("u", USER_1)
                .query((rs, i) -> new MileageAccountRow(
                        rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getBoolean(6)))
                .single();
        assertThat(afterRefund.earnedBalance()).isEqualTo(700L);
        assertThat(afterRefund.migratedBalance()).isEqualTo(300L);
    }

    @Test
    @DisplayName("API-MIL-11 예외: 권한 403, 멱등키 불일치 400, 차수 교체·역전·충돌·잔액부족·종결 결제 409")
    void enforcesApiMil11ValidationAndConflictRules() throws Exception {
        Instant now = databaseTime.now();
        seedAccount(USER_1, 500L, 0L, false, now);

        // payment가 아닌 호출자 -> 403 MIL_FORBIDDEN
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.BILLING).idempotencyKey(PAY_1 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":300}
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));

        // 멱등 키 불일치 -> 400 MIL_IDEMPOTENCY_KEY_MISMATCH
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_1 + ":99"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":300}
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_IDEMPOTENCY_KEY_MISMATCH"));

        // seq=1 300P 보류 성공
        reservePaymentMileage.execute(PAY_1 + ":1", new ReservePaymentMileage.Command(PAY_1, 1L, USER_1, "001", 300));

        // 같은 차수 다른 금액 -> 409 MIL_HOLD_CONFLICT
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_1 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":400}
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_HOLD_CONFLICT"));

        // seq=2 400P -> seq=1 SUPERSEDED 해제 후 400P 보류 성공
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_1 + ":2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":2,"userId":"%s","tenantId":"001","amount":400}
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.amount").value(400));

        // 작은 차수 seq=1 재요청 -> 409 MIL_HOLD_SEQ_STALE
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_1 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":300}
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_HOLD_SEQ_STALE"));

        // seq=3 600P 잔액 부족 -> 409 MIL_BALANCE_INSUFFICIENT (REJECTED 행 저장 확인)
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_1 + ":3"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":3,"userId":"%s","tenantId":"001","amount":600}
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BALANCE_INSUFFICIENT"));
        assertThat(jdbc.sql("SELECT reject_reason FROM payment_hold WHERE payment_id = :p AND request_seq = 3")
                        .param("p", PAY_1)
                        .query(String.class)
                        .single())
                .isEqualTo("INSUFFICIENT");

        // EV-PAY-01 선도착(EXPIRED) -> 뒤늦은 API-MIL-11은 409 MIL_PAYMENT_CLOSED
        closePaymentMileage.execute(new ClosePaymentMileage.Command(PAY_2, USER_1, "001", "EXPIRED", now, 1L, "EVENT"));
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_2 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":100}
                                """.formatted(PAY_2, USER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_PAYMENT_CLOSED"));
    }

    @Test
    @DisplayName("F-MIL-07 탈퇴 회원 보류 해제(EXPIRE/HOLD) 및 환불(EXPIRE/REFUND)은 적립분만 회계연도 소멸, 이관분은 D-MIL-43 비율 분리")
    void expiresWithdrawnUserHoldAndRefundSeparatingEarnedAndMigrated() {
        Instant now = databaseTime.now();
        // 1. 탈퇴 전 500P(이관 300 + 적립 200) 보류 후 탈퇴 상태(남은 가용 0P, held=balance)로 전환
        seedAccount(USER_1, 200L, 300L, false, now);
        seedMigration("mig-001", USER_1, "001", 200, now.minusSeconds(120));
        seedMigration("mig-002", USER_1, "002", 100, now.minusSeconds(60));
        reservePaymentMileage.execute(PAY_1 + ":1", new ReservePaymentMileage.Command(PAY_1, 1L, USER_1, "001", 500));

        // 탈퇴 확정 상태 시뮬레이션 (earned==held_earned, migrated==held_migrated)
        jdbc.sql("UPDATE mileage_account SET is_withdrawn = true, withdrawn_at = :w WHERE user_id = :u")
                .param("w", Timestamp.from(now))
                .param("u", USER_1)
                .update();

        // 결제 만료 -> EXPIRED_WITHDRAWN + EXPIRE(HOLD) 원장 + annual_budget(200) + migration_tenant_total(001:200, 002:100)
        closePaymentMileage.execute(new ClosePaymentMileage.Command(PAY_1, USER_1, "001", "EXPIRED", now, 1L, "EVENT"));

        int fiscalYear = now.atOffset(KST).getYear();
        Long expiredEarned = jdbc.sql("SELECT expired_earned_total FROM annual_budget WHERE fiscal_year = :y")
                .param("y", fiscalYear)
                .query(Long.class)
                .single();
        assertThat(expiredEarned).isEqualTo(200L);
        assertThat(jdbc.sql("SELECT expired_total FROM migration_tenant_total WHERE tenant_id = '001'")
                        .query(Long.class)
                        .single())
                .isEqualTo(200L);
        assertThat(jdbc.sql("SELECT expired_total FROM migration_tenant_total WHERE tenant_id = '002'")
                        .query(Long.class)
                        .single())
                .isEqualTo(100L);

        // 2. 탈퇴 후 과거 성공 결제(PAY_2: 적립 100 + 이관 50 사용 확정) 환불 150P 도착 -> 잔액 0 유지,
        // EXPIRE(REFUND) 원장 + annual_budget +100(적립분만) + migration_tenant_total +50(이관분)
        paymentHoldRepository.insertUseLedgerIfAbsent(
                "0193d4e7-1da0-7fa4-a501-000000009101", USER_1, "001", 150, 100, 50, now.minusSeconds(300), PAY_2);
        restoreRefundMileage.execute(
                new RestoreRefundMileage.Command(PAY_2, "ref-withdrawn-1", USER_1, "001", 150, now));
        assertThat(jdbc.sql("SELECT expired_earned_total FROM annual_budget WHERE fiscal_year = :y")
                        .param("y", fiscalYear)
                        .query(Long.class)
                        .single())
                .isEqualTo(300L);
        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :u")
                        .param("u", USER_1)
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-MIL-08 미종결 결제 보류 자동 대사: 5분 경과 건 SUCCEEDED 확정, NOT_FOUND 해제, PENDING 백오프(1→5→10분)")
    void reconcilesOpenPaymentHoldsWithBackoff() {
        Instant now = databaseTime.now();
        seedAccount(USER_1, 1000L, 0L, false, now);

        reservePaymentMileage.execute(PAY_1 + ":1", new ReservePaymentMileage.Command(PAY_1, 1L, USER_1, "001", 200));
        reservePaymentMileage.execute(PAY_2 + ":1", new ReservePaymentMileage.Command(PAY_2, 1L, USER_1, "001", 300));
        reservePaymentMileage.execute(PAY_3 + ":1", new ReservePaymentMileage.Command(PAY_3, 1L, USER_1, "002", 100));

        // 5분 경과 상태로 조정
        jdbc.sql("UPDATE payment_hold SET next_check_at = :past WHERE status = 'HELD'")
                .param("past", Timestamp.from(now.minusSeconds(10)))
                .update();

        when(paymentPort.queryPaymentStatuses(anyList()))
                .thenReturn(Optional.of(List.of(
                        new PaymentStatusItem(PAY_1, true, "SUCCEEDED", now, 1L),
                        new PaymentStatusItem(PAY_2, false, null, null, null),
                        new PaymentStatusItem(PAY_3, true, "PENDING", null, 1L))));

        int processed = reconcileOpenPaymentHolds.execute();

        assertThat(processed).isEqualTo(3);
        assertThat(jdbc.sql("SELECT status FROM payment_hold WHERE payment_id = :p")
                        .param("p", PAY_1)
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("SELECT status FROM payment_hold WHERE payment_id = :p")
                        .param("p", PAY_2)
                        .query(String.class)
                        .single())
                .isEqualTo("RELEASED");
        assertThat(jdbc.sql("SELECT check_count FROM payment_hold WHERE payment_id = :p")
                        .param("p", PAY_3)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-MIL-11 환불 복구 대조: 누락 환불 API-PAY-14 보충 후 DONE, 미해결 불일치는 MISMATCH + EV-COM-01 1회 발행")
    void reconcilesDailyRefundsAndAlertsOnMismatch() throws Exception {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        Instant refundAt = yesterday.atTime(12, 0).atOffset(KST).toInstant();
        seedAccount(USER_1, 1000L, 0L, false, now);
        // 원 결제 PAY_1 USE 원장 시드(적립 300P 사용 확정)
        paymentHoldRepository.insertUseLedgerIfAbsent(
                "0193d4e7-1da0-7fa4-a501-000000009102", USER_1, "001", 300, 300, 0, refundAt.minusSeconds(600), PAY_1);

        // 지자체 001: 누락 1건(300P)을 API-PAY-14로 채워 DONE
        when(paymentPort.fetchDailyRefundSummary("001", yesterday))
                .thenReturn(Optional.of(new DailyRefundSummary("001", yesterday, 1, 300L)));
        when(paymentPort.fetchDailyRefunds("001", yesterday, null, 1000))
                .thenReturn(Optional.of(new DailyRefundPage(
                        List.of(new DailyRefundItem("ref-fill-1", PAY_1, USER_1, "001", 300, refundAt)), null, 1000)));

        // 지자체 002: 합계는 1건 500P인데 목록은 비어 있어 채운 뒤에도 불일치 -> MISMATCH + EV-COM-01 1회
        when(paymentPort.fetchDailyRefundSummary("002", yesterday))
                .thenReturn(Optional.of(new DailyRefundSummary("002", yesterday, 1, 500L)));
        when(paymentPort.fetchDailyRefunds("002", yesterday, null, 1000))
                .thenReturn(Optional.of(new DailyRefundPage(List.of(), null, 1000)));

        int done = reconcileDailyRefunds.execute();

        assertThat(done).isEqualTo(1);
        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(yesterday))
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '002' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(yesterday))
                        .query(String.class)
                        .single())
                .isEqualTo("MISMATCH");

        List<String> opsPayloads = jdbc.sql(
                        "SELECT payload::text FROM outbox_event WHERE event_type = 'EV-COM-01' AND payload->>'alertType' = 'MIL_REFUND_MISMATCH'")
                .query(String.class)
                .list();
        assertThat(opsPayloads).hasSize(1);
        JsonNode alert = json.readTree(opsPayloads.getFirst());
        assertThat(alert.path("params").path("paymentSum").asString()).isEqualTo("500");
        assertThat(alert.path("params").path("localSum").asString()).isEqualTo("0");
    }

    @Test
    @DisplayName("F-MIL-07 2-pod 동시성: 같은 회원의 두 결제가 잔액(500P)을 넘겨 동시 보류 요청 시 한쪽만 성공한다")
    void preventsOverdraftUnderConcurrentHolds() {
        Instant now = databaseTime.now();
        seedAccount(USER_1, 500L, 0L, false, now);

        List<ConcurrentCalls.Outcome<ReservePaymentMileage.Result>> outcomes = ConcurrentCalls.together(
                () -> reservePaymentMileage.execute(
                        PAY_1 + ":1", new ReservePaymentMileage.Command(PAY_1, 1L, USER_1, "001", 400)),
                () -> reservePaymentMileage.execute(
                        PAY_2 + ":1", new ReservePaymentMileage.Command(PAY_2, 1L, USER_1, "001", 400)));

        long succeeded = outcomes.stream().filter(o -> o.error() == null).count();
        long failed = outcomes.stream().filter(o -> o.error() != null).count();
        assertThat(succeeded).isEqualTo(1);
        assertThat(failed).isEqualTo(1);
        assertThat(jdbc.sql("SELECT held_earned FROM mileage_account WHERE user_id = :u")
                        .param("u", USER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(400L);
    }

    @Test
    @DisplayName(
            "API-MIL-11·F-MIL-07 추가 예외: 400 입력 오류, 탈퇴 회원 상위 차수 보류(409 WITHDRAWN), REJECTED 재호출, 0P 최종 차수 EARLIER_SEQ 해제")
    void coversWithdrawnHigherSeqRejectedRetryAndEarlierSeqRelease() throws Exception {
        Instant now = databaseTime.now();
        seedAccount(USER_1, 500L, 0L, false, now);

        // 1. amount = 0 -> 400 MIL_INVALID_REQUEST
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_1 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":0}
                                """.formatted(PAY_1, USER_1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_INVALID_REQUEST"));

        // 2. seq=1 300P 보류 후 마지막 승인 요청이 0P(finalSeq=2)로 SUCCEEDED -> 앞 차수 EARLIER_SEQ 해제, USE 원장 미생성
        reservePaymentMileage.execute(PAY_1 + ":1", new ReservePaymentMileage.Command(PAY_1, 1L, USER_1, "001", 300));
        closePaymentMileage.execute(
                new ClosePaymentMileage.Command(PAY_1, USER_1, "001", "SUCCEEDED", now, 2L, "EVENT"));
        assertThat(jdbc.sql("SELECT close_cause FROM payment_hold WHERE payment_id = :p AND request_seq = 1")
                        .param("p", PAY_1)
                        .query(String.class)
                        .single())
                .isEqualTo("EARLIER_SEQ");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE payment_id = :p AND entry_type = 'USE'")
                        .param("p", PAY_1)
                        .query(Integer.class)
                        .single())
                .isZero();

        // 3. 잔액 부족 REJECTED 동일 차수 재호출 시 409 MIL_BALANCE_INSUFFICIENT 재반환
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_2 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":900}
                                """.formatted(PAY_2, USER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BALANCE_INSUFFICIENT"));
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_2 + ":1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":900}
                                """.formatted(PAY_2, USER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BALANCE_INSUFFICIENT"));

        // 4. 탈퇴 전 HELD 보유 회원이 탈퇴 후 상위 차수 보류 요청 -> ck_acct_withdrawn 위반 없이 409 MIL_USER_WITHDRAWN
        reservePaymentMileage.execute(PAY_3 + ":1", new ReservePaymentMileage.Command(PAY_3, 1L, USER_1, "002", 500));
        jdbc.sql("UPDATE mileage_account SET is_withdrawn = true, withdrawn_at = :w WHERE user_id = :u")
                .param("w", Timestamp.from(now))
                .param("u", USER_1)
                .update();
        mvc.perform(post(RESERVATIONS_URL)
                        .with(TrustedRequests.fromService(ServiceModule.PAYMENT).idempotencyKey(PAY_3 + ":2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"paymentId":"%s","requestSeq":2,"userId":"%s","tenantId":"002","amount":100}
                                """.formatted(PAY_3, USER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_USER_WITHDRAWN"));
        assertThat(jdbc.sql("SELECT status FROM payment_hold WHERE payment_id = :p AND request_seq = 1")
                        .param("p", PAY_3)
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
    }

    @Test
    @DisplayName("F-MIL-08 E1 및 F-MIL-11 E1·E2: 503 백오프·5분 재시도·동일 refundReasonId 금액 충돌 시 MISMATCH + EV-COM-01")
    void handlesReconcileOutageRetryAndRefundAmountConflict() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        Instant refundAt = yesterday.atTime(12, 0).atOffset(KST).toInstant();
        seedAccount(USER_1, 1000L, 0L, false, now);

        // 1. F-MIL-08 E1: payment 503 무응답 시 보류 상태 유지 + check_count 증가(백오프)
        reservePaymentMileage.execute(PAY_1 + ":1", new ReservePaymentMileage.Command(PAY_1, 1L, USER_1, "001", 200));
        jdbc.sql("UPDATE payment_hold SET next_check_at = :past WHERE payment_id = :p")
                .param("past", Timestamp.from(now.minusSeconds(10)))
                .param("p", PAY_1)
                .update();
        when(paymentPort.queryPaymentStatuses(anyList())).thenReturn(Optional.empty());
        assertThat(reconcileOpenPaymentHolds.execute()).isZero();
        assertThat(jdbc.sql("SELECT check_count FROM payment_hold WHERE payment_id = :p")
                        .param("p", PAY_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // 2. F-MIL-11 E1: 001 무응답 -> retry_at 기록(PENDING 유지), 002 정상 DONE. 이후 재시도 시 001 DONE
        when(paymentPort.fetchDailyRefundSummary("001", yesterday)).thenReturn(Optional.empty());
        when(paymentPort.fetchDailyRefundSummary("002", yesterday))
                .thenReturn(Optional.of(new DailyRefundSummary("002", yesterday, 0, 0L)));
        assertThat(reconcileDailyRefunds.execute()).isEqualTo(1);
        assertThat(jdbc.sql(
                                "SELECT retry_at IS NOT NULL FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(yesterday))
                        .query(Boolean.class)
                        .single())
                .isTrue();

        // retry_at 도달 후 재시도: 001에 기존 300P 환불이 있는데 payment가 같은 refundReasonId로 400P 응답 -> 금액 충돌 MISMATCH!
        paymentHoldRepository.insertUseLedgerIfAbsent(
                "0193d4e7-1da0-7fa4-a501-000000009103", USER_1, "001", 400, 400, 0, refundAt.minusSeconds(600), PAY_2);
        restoreRefundMileage.execute(
                new RestoreRefundMileage.Command(PAY_2, "ref-conflict-1", USER_1, "001", 300, refundAt));
        jdbc.sql("UPDATE refund_reconcile SET retry_at = :past WHERE tenant_id = '001' AND target_date = :d")
                .param("past", Timestamp.from(now.minusSeconds(10)))
                .param("d", java.sql.Date.valueOf(yesterday))
                .update();
        when(paymentPort.fetchDailyRefundSummary("001", yesterday))
                .thenReturn(Optional.of(new DailyRefundSummary("001", yesterday, 1, 400L)));
        when(paymentPort.fetchDailyRefunds("001", yesterday, null, 1000))
                .thenReturn(Optional.of(new DailyRefundPage(
                        List.of(new DailyRefundItem("ref-conflict-1", PAY_2, USER_1, "001", 400, refundAt)),
                        null,
                        1000)));

        assertThat(reconcileDailyRefunds.retryPending()).isZero();
        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(yesterday))
                        .query(String.class)
                        .single())
                .isEqualTo("MISMATCH");
        // 잔액은 원래 1000 + 300 = 1300 유지(충돌 금액 400 미반영)
        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :u")
                        .param("u", USER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(1300L);
    }

    @Test
    @DisplayName("F-MIL-07 환불 선도착(USE 원장 미확정) 시 재시도 예외로 보류하고, 결제 확정 후 이관·적립 분담이 정확히 복구된다")
    void defersRefundUntilUseLedgerConfirmedAndRestoresExactMigratedSplit() {
        Instant now = databaseTime.now();
        // 이관 500P만 보유한 회원이 500P 보류
        seedAccount(USER_1, 0L, 500L, false, now);
        reservePaymentMileage.execute(PAY_1 + ":1", new ReservePaymentMileage.Command(PAY_1, 1L, USER_1, "001", 500));

        // EV-PAY-02가 EV-PAY-01보다 먼저 도착 -> PaymentUseNotConfirmedException으로 롤백(적립분 오배분 방지)
        RestoreRefundMileage.Command refundCmd =
                new RestoreRefundMileage.Command(PAY_1, "ref-early-1", USER_1, "001", 500, now);
        assertThatThrownBy(() -> restoreRefundMileage.execute(refundCmd))
                .isInstanceOf(RestoreRefundMileage.PaymentUseNotConfirmedException.class);

        // EV-PAY-01 SUCCEEDED 도착(이관 500P 사용 확정) 후 환불 재시도 -> 적립 0P, 이관 500P 정확히 복구
        closePaymentMileage.execute(
                new ClosePaymentMileage.Command(PAY_1, USER_1, "001", "SUCCEEDED", now, 1L, "EVENT"));
        assertThat(restoreRefundMileage.execute(refundCmd)).isEqualTo(RestoreRefundMileage.Outcome.APPLIED);

        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :u")
                        .param("u", USER_1)
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT migrated_balance FROM mileage_account WHERE user_id = :u")
                        .param("u", USER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(500L);
    }

    @Test
    @DisplayName("F-MIL-07·11 추가 회귀: 월 교차 사용 총액, 중복 이벤트, 탈퇴 회원 보류 성공 확정, mileageLastSeq=null 스킵, 누락일 백필")
    void coversCrossMonthUsageDuplicateEventsWithdrawnSuccessNullSeqAndMissedDayBackfill() {
        Instant jan = LocalDate.of(2026, 1, 15).atTime(12, 0).atOffset(KST).toInstant();
        Instant feb = LocalDate.of(2026, 2, 10).atTime(12, 0).atOffset(KST).toInstant();
        seedAccount(USER_1, 800L, 0L, false, jan);

        // 1. 1월 결제 500P 확정 + 중복 EV-PAY-01 재전달 -> 1월 used_total = +500 (1회만 반영)
        reservePaymentMileage.execute(PAY_1 + ":1", new ReservePaymentMileage.Command(PAY_1, 1L, USER_1, "001", 500));
        closePaymentMileage.execute(
                new ClosePaymentMileage.Command(PAY_1, USER_1, "001", "SUCCEEDED", jan, 1L, "EVENT"));
        closePaymentMileage.execute(
                new ClosePaymentMileage.Command(PAY_1, USER_1, "001", "SUCCEEDED", jan, 1L, "EVENT"));

        // 2월 환불 300P + 중복 EV-PAY-02 재전달 -> 2월 used_total = -300 (1회만 반영)
        restoreRefundMileage.execute(new RestoreRefundMileage.Command(PAY_1, "ref-feb-1", USER_1, "001", 300, feb));
        restoreRefundMileage.execute(new RestoreRefundMileage.Command(PAY_1, "ref-feb-1", USER_1, "001", 300, feb));

        assertThat(jdbc.sql(
                                "SELECT used_total FROM tenant_month_usage WHERE target_month = DATE '2026-01-01' AND tenant_id = '001'")
                        .query(Long.class)
                        .single())
                .isEqualTo(500L);
        assertThat(jdbc.sql(
                                "SELECT used_total FROM tenant_month_usage WHERE target_month = DATE '2026-02-01' AND tenant_id = '001'")
                        .query(Long.class)
                        .single())
                .isEqualTo(-300L);

        // 2. mileageLastSeq == null인 EV-PAY-01은 payment_mileage를 만들지 않고 스킵
        closePaymentMileage.execute(
                new ClosePaymentMileage.Command(PAY_2, USER_1, "001", "SUCCEEDED", jan, null, "EVENT"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM payment_mileage WHERE payment_id = :p")
                        .param("p", PAY_2)
                        .query(Integer.class)
                        .single())
                .isZero();

        // 3. 탈퇴 회원의 기존 보류가 결제 성공(SUCCEEDED)으로 확정 -> 사용 확정(USE), 소멸 미발생
        String withdrawnSuccessUser = "0193d4e7-1da0-7fa4-a501-000000000499";
        seedAccount(withdrawnSuccessUser, 300L, 0L, false, jan);
        reservePaymentMileage.execute(
                PAY_3 + ":1", new ReservePaymentMileage.Command(PAY_3, 1L, withdrawnSuccessUser, "001", 300));
        jdbc.sql("UPDATE mileage_account SET is_withdrawn = true, withdrawn_at = :w WHERE user_id = :u")
                .param("w", Timestamp.from(jan))
                .param("u", withdrawnSuccessUser)
                .update();
        closePaymentMileage.execute(
                new ClosePaymentMileage.Command(PAY_3, withdrawnSuccessUser, "001", "SUCCEEDED", jan, 1L, "EVENT"));
        assertThat(jdbc.sql("SELECT status FROM payment_hold WHERE payment_id = :p AND request_seq = 1")
                        .param("p", PAY_3)
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE payment_id = :p AND entry_type = 'USE'")
                        .param("p", PAY_3)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // 4. F-MIL-11 누락일 백필: 3일 전까지만 DONE인 상태에서 execute() 호출 -> 2일 전·1일 전 모두 등록·대조
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        LocalDate twoDaysAgo = yesterday.minusDays(1);
        LocalDate threeDaysAgo = yesterday.minusDays(2);
        jdbc.sql("""
                        INSERT INTO refund_reconcile (
                            tenant_id, target_date, status, payment_count, payment_sum, local_count, local_sum,
                            filled_count, completed_at
                        )
                        VALUES ('001', :d, 'DONE', 0, 0, 0, 0, 0, :now)
                        """)
                .param("d", java.sql.Date.valueOf(threeDaysAgo))
                .param("now", Timestamp.from(now))
                .update();
        when(paymentPort.fetchDailyRefundSummary("001", twoDaysAgo))
                .thenReturn(Optional.of(new DailyRefundSummary("001", twoDaysAgo, 0, 0L)));
        when(paymentPort.fetchDailyRefundSummary("001", yesterday))
                .thenReturn(Optional.of(new DailyRefundSummary("001", yesterday, 0, 0L)));
        when(paymentPort.fetchDailyRefundSummary("002", yesterday))
                .thenReturn(Optional.of(new DailyRefundSummary("002", yesterday, 0, 0L)));

        reconcileDailyRefunds.execute();

        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(twoDaysAgo))
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(yesterday))
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
    }

    @Test
    @DisplayName("F-MIL-11 E1 · D-MIL-48 환불 복구 대조가 1시간 넘게 끝나지 않으면 EV-COM-01을 1회만 발행하고 재시도는 유지한다")
    void publishesDelayOpsAlertOnceAfterOneHour() {
        Instant now = databaseTime.now();
        LocalDate targetDate = now.atOffset(KST).toLocalDate().minusDays(1);
        String causeId = "REFUND_RECONCILE_DELAYED:001:" + targetDate;

        // 1) 시작 후 59분 경과: 1시간 미만이라 경보 미발행, retry_at만 갱신
        jdbc.sql("""
                        INSERT INTO refund_reconcile (tenant_id, target_date, status, filled_count, created_at)
                        VALUES ('001', :d, 'PENDING', 0, :createdAt)
                        """)
                .param("d", java.sql.Date.valueOf(targetDate))
                .param("createdAt", Timestamp.from(now.minusSeconds(59 * 60L)))
                .update();
        when(paymentPort.fetchDailyRefundSummary("001", targetDate)).thenReturn(Optional.empty());

        assertThat(reconcileDailyRefunds.retryPending()).isZero();
        assertThat(jdbc.sql(
                                "SELECT delay_alerted_at FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(Timestamp.class)
                        .optional())
                .isEmpty();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(Integer.class)
                        .single())
                .isZero();

        // 2) 시작 후 65분 경과: 1시간 초과로 EV-COM-01 1회 발행, status는 PENDING 유지
        jdbc.sql("""
                        UPDATE refund_reconcile
                        SET created_at = :createdAt, retry_at = :retryAt
                        WHERE tenant_id = '001' AND target_date = :d
                        """)
                .param("createdAt", Timestamp.from(now.minusSeconds(65 * 60L)))
                .param("retryAt", Timestamp.from(now.minusSeconds(60)))
                .param("d", java.sql.Date.valueOf(targetDate))
                .update();

        assertThat(reconcileDailyRefunds.retryPending()).isZero();
        assertThat(jdbc.sql(
                                "SELECT delay_alerted_at FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(Timestamp.class)
                        .optional())
                .isPresent();
        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql(
                                "SELECT payload->>'alertType' FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(String.class)
                        .single())
                .isEqualTo("MIL_REFUND_RECONCILE_DELAYED");
        assertThat(jdbc.sql(
                                "SELECT payload->'params'->>'targetDate' FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(String.class)
                        .single())
                .isEqualTo(targetDate.toString());
        assertThat(jdbc.sql(
                                "SELECT (payload->'params'->>'delayedMinutes')::bigint FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(Long.class)
                        .single())
                .isGreaterThanOrEqualTo(60L);

        // 3) 추가 무응답 재시도: 경보는 중복 발행되지 않음
        jdbc.sql("UPDATE refund_reconcile SET retry_at = :retryAt WHERE tenant_id = '001' AND target_date = :d")
                .param("retryAt", Timestamp.from(now.minusSeconds(60)))
                .param("d", java.sql.Date.valueOf(targetDate))
                .update();
        assertThat(reconcileDailyRefunds.retryPending()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // 4) payment 복구 후 재시도: 정상 DONE 전환
        jdbc.sql("UPDATE refund_reconcile SET retry_at = :retryAt WHERE tenant_id = '001' AND target_date = :d")
                .param("retryAt", Timestamp.from(now.minusSeconds(60)))
                .param("d", java.sql.Date.valueOf(targetDate))
                .update();
        when(paymentPort.fetchDailyRefundSummary("001", targetDate))
                .thenReturn(Optional.of(new DailyRefundSummary("001", targetDate, 0, 0L)));
        assertThat(reconcileDailyRefunds.retryPending()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
    }

    @Test
    @DisplayName("F-MIL-11 E1 · D-MIL-48 59분 실패 후 64분 재시도가 성공해도 1시간 지연 경보(EV-COM-01)를 1회 발행한 뒤 DONE 전환한다")
    void publishesDelayOpsAlertWhenRetrySucceedsAfterOneHour() {
        Instant now = databaseTime.now();
        LocalDate targetDate = now.atOffset(KST).toLocalDate().minusDays(1);
        String causeId = "REFUND_RECONCILE_DELAYED:001:" + targetDate;

        // 1) 59분 경과 시점 무응답 -> 경보 미발행, retry_at 예약
        jdbc.sql("""
                        INSERT INTO refund_reconcile (tenant_id, target_date, status, filled_count, created_at)
                        VALUES ('001', :d, 'PENDING', 0, :createdAt)
                        """)
                .param("d", java.sql.Date.valueOf(targetDate))
                .param("createdAt", Timestamp.from(now.minusSeconds(59 * 60L)))
                .update();
        when(paymentPort.fetchDailyRefundSummary("001", targetDate)).thenReturn(Optional.empty());
        assertThat(reconcileDailyRefunds.retryPending()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(Integer.class)
                        .single())
                .isZero();

        // 2) 64분 경과 시점 정상 응답 -> EV-COM-01 1회 발행 후 DONE 전환
        jdbc.sql("""
                        UPDATE refund_reconcile
                        SET created_at = :createdAt, retry_at = :retryAt
                        WHERE tenant_id = '001' AND target_date = :d
                        """)
                .param("createdAt", Timestamp.from(now.minusSeconds(64 * 60L)))
                .param("retryAt", Timestamp.from(now.minusSeconds(60)))
                .param("d", java.sql.Date.valueOf(targetDate))
                .update();
        when(paymentPort.fetchDailyRefundSummary("001", targetDate))
                .thenReturn(Optional.of(new DailyRefundSummary("001", targetDate, 0, 0L)));

        assertThat(reconcileDailyRefunds.retryPending()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql(
                                "SELECT delay_alerted_at FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(Timestamp.class)
                        .optional())
                .isPresent();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-MIL-11 E1 · D-MIL-48 1시간 경과 후 scheduleRetry 도달 전 런타임 예외가 반복돼도 EV-COM-01을 1회 발행한다")
    void publishesDelayOpsAlertWhenRuntimeExceptionOccursBeforeScheduleRetry() {
        Instant now = databaseTime.now();
        LocalDate targetDate = now.atOffset(KST).toLocalDate().minusDays(1);
        String causeId = "REFUND_RECONCILE_DELAYED:001:" + targetDate;

        jdbc.sql("""
                        INSERT INTO refund_reconcile (tenant_id, target_date, status, filled_count, created_at, retry_at)
                        VALUES ('001', :d, 'PENDING', 0, :createdAt, :retryAt)
                        """)
                .param("d", java.sql.Date.valueOf(targetDate))
                .param("createdAt", Timestamp.from(now.minusSeconds(70 * 60L)))
                .param("retryAt", Timestamp.from(now.minusSeconds(60)))
                .update();
        when(paymentPort.fetchDailyRefundSummary("001", targetDate))
                .thenThrow(new IllegalStateException("unexpected local failure"));

        // 1차 실행: 예외가 발생해도 지연 경보는 1회 발행, 행은 PENDING 유지
        assertThat(reconcileDailyRefunds.retryPending()).isZero();
        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql(
                                "SELECT delay_alerted_at FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(Timestamp.class)
                        .optional())
                .isPresent();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // 2차 실행: 동일 예외가 반복돼도 경보는 중복 발행되지 않음
        assertThat(reconcileDailyRefunds.retryPending()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", causeId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName(
            "F-MIL-11 E1 · D-MIL-48 대조 시작 시 1시간 미만(59분 59초)이었다가 처리 도중 1시간을 넘겨 DONE·MISMATCH 전환돼도 EV-COM-01을 1회 발행한다")
    void publishesDelayOpsAlertWhenOneHourBoundaryCrossedDuringReconcile() {
        Instant now = databaseTime.now();
        LocalDate targetDate = now.atOffset(KST).toLocalDate().minusDays(1);
        String doneCauseId = "REFUND_RECONCILE_DELAYED:001:" + targetDate;
        String mismatchCauseId = "REFUND_RECONCILE_DELAYED:002:" + targetDate;

        // 1) 001: 59분 59초에 재시도 시작 -> payment 응답 시점에 60분 1초 경과 -> DONE 전환 직전 지연 경보 1회 발행
        jdbc.sql("""
                        INSERT INTO refund_reconcile (tenant_id, target_date, status, filled_count, created_at, retry_at)
                        VALUES ('001', :d, 'PENDING', 0, :createdAt, :retryAt)
                        """)
                .param("d", java.sql.Date.valueOf(targetDate))
                .param("createdAt", Timestamp.from(now.minusSeconds(59 * 60L + 59)))
                .param("retryAt", Timestamp.from(now.minusSeconds(1)))
                .update();
        when(paymentPort.fetchDailyRefundSummary("001", targetDate)).thenAnswer(invocation -> {
            // 대조 도중 1시간 경계를 넘긴 상황(60분 1초 경과)을 재현한다
            jdbc.sql("UPDATE refund_reconcile SET created_at = :crossed WHERE tenant_id = '001' AND target_date = :d")
                    .param("crossed", Timestamp.from(databaseTime.now().minusSeconds(60 * 60L + 1)))
                    .param("d", java.sql.Date.valueOf(targetDate))
                    .update();
            return Optional.of(new DailyRefundSummary("001", targetDate, 0, 0L));
        });

        // 2) 002: 59분 59초에 재시도 시작 -> 목록 조회 시점에 60분 1초 경과 -> MISMATCH 전환 직전 지연 경보 1회 + 불일치 경보 1회 발행
        jdbc.sql("""
                        INSERT INTO refund_reconcile (tenant_id, target_date, status, filled_count, created_at, retry_at)
                        VALUES ('002', :d, 'PENDING', 0, :createdAt, :retryAt)
                        """)
                .param("d", java.sql.Date.valueOf(targetDate))
                .param("createdAt", Timestamp.from(now.minusSeconds(59 * 60L + 59)))
                .param("retryAt", Timestamp.from(now.minusSeconds(1)))
                .update();
        when(paymentPort.fetchDailyRefundSummary("002", targetDate))
                .thenReturn(Optional.of(new DailyRefundSummary("002", targetDate, 1, 500L)));
        when(paymentPort.fetchDailyRefunds("002", targetDate, null, 1000)).thenAnswer(invocation -> {
            jdbc.sql("UPDATE refund_reconcile SET created_at = :crossed WHERE tenant_id = '002' AND target_date = :d")
                    .param("crossed", Timestamp.from(databaseTime.now().minusSeconds(60 * 60L + 1)))
                    .param("d", java.sql.Date.valueOf(targetDate))
                    .update();
            return Optional.of(new DailyRefundPage(List.of(), null, 1000));
        });

        assertThat(reconcileDailyRefunds.retryPending()).isEqualTo(1);

        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql(
                                "SELECT delay_alerted_at FROM refund_reconcile WHERE tenant_id = '001' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(Timestamp.class)
                        .optional())
                .isPresent();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", doneCauseId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        assertThat(jdbc.sql("SELECT status FROM refund_reconcile WHERE tenant_id = '002' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(String.class)
                        .single())
                .isEqualTo("MISMATCH");
        assertThat(jdbc.sql(
                                "SELECT delay_alerted_at FROM refund_reconcile WHERE tenant_id = '002' AND target_date = :d")
                        .param("d", java.sql.Date.valueOf(targetDate))
                        .query(Timestamp.class)
                        .optional())
                .isPresent();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-COM-01' AND message_key = :k")
                        .param("k", mismatchCauseId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }
}
