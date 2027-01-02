package com.moduta.account;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.manualcheck.AssignManualCheck;
import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.staff.*;
import com.moduta.account.application.withdrawal.RecheckWithdrawals;
import com.moduta.account.infra.client.*;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-26 시민 탈퇴 결과 재확인 A2. PostgreSQL의 수동 이관부터 API-ACC-75의 확정 응답까지 확인한다. */
@TestPropertySource(
        properties = {
            "moduta.account.withdrawal-replay.capture-enabled=true",
            "moduta.account.withdrawal-replay.dispatch-enabled=true"
        })
class ManualWithdrawalRecheckIntegrationTest extends ManualRecheckSupport {
    private static final String REASON = "서비스 복구 뒤 잠금 확인";

    @Autowired
    AssignManualCheck assign;

    @Autowired
    RecheckWithdrawals scheduled;

    @Autowired
    JsonMapper json;

    @MockitoBean
    RentalWithdrawalClient rental;

    @MockitoBean
    BillingWithdrawalClient billing;

    @MockitoBean
    DatabaseTime time;

    @MockitoSpyBean
    Outbox outbox;

    @Autowired
    Passwords passwords;

    private StaffActor root;
    private StaffActor operator;
    private String member;
    private String origin;
    private String check;
    private String key;
    private Instant accepted;
    private volatile Instant now;

    @BeforeEach
    void handoff() {
        now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        when(time.now()).thenAnswer(i -> now);
        accepted = now.minusSeconds(9000);
        root = staff("ROOT", null, "최고관리");
        operator = staff("ACCOUNT_OPERATOR", null, "운영하나");
        member = id();
        origin = id();
        check = id();
        key = id();
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at,session_version)
            VALUES (?,'CITIZEN','WITHDRAWING','member01',?,now(),1)
            """).params(member, passwords.hash(id())).update();
        jdbc.sql("""
            INSERT INTO login_session(account_id,session_id,session_version,record_no,login_at,absolute_expires_at,is_auto_login)
            VALUES (?,?,1,0,now(),now()+interval '1 hour',false)
            """).params(member, id()).update();
        jdbc.sql("""
            INSERT INTO withdrawal_request(withdrawal_id,account_id,receipt_hash,receipt_expires_at,accepted_at,
                is_forfeit_agreed,consent_scope,status,rental_lock,billing_lock,check_count,first_deadline,first_retry_at)
            VALUES (?,?,?,now()+interval '1 day',?,true,'v1','PENDING','UNKNOWN','WAITING',9,now(),now()+interval '2 minutes')
            """).params(origin, member, id(), Timestamp.from(accepted)).update();
        assertThat(jdbc.sql("SELECT handoff_withdrawal(?,?::uuid,'central.account.ops-alert-requested','{}'::jsonb,?)")
                        .params(origin, id(), check)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assign.execute(root, check, operator.id(), 0, "탈퇴 확인 담당 배정");
        doAnswer(i -> approveRental()).when(rental).lock(anyString(), any());
        doAnswer(i -> approveBilling()).when(billing).lock(anyString(), any());
    }

    private ApiResponse<RentalWithdrawalClient.Reply> approveRental() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        assertThat(
                        value(
                                "SELECT count(*) FROM withdrawal_attempt WHERE service='BILLING' AND called_at IS NULL AND result='CLAIMED'"))
                .isEqualTo("1");
        return ApiResponse.of(new RentalWithdrawalClient.Reply("LOCKED", null, false, now));
    }

    private ApiResponse<BillingWithdrawalClient.Reply> approveBilling() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        assertThat(value("SELECT rental_lock FROM withdrawal_request")).isEqualTo("APPROVED");
        assertThat(
                        value(
                                "SELECT count(*) FROM withdrawal_attempt WHERE service='BILLING' AND called_at IS NOT NULL AND result='CLAIMED'"))
                .isEqualTo("1");
        return ApiResponse.of(new BillingWithdrawalClient.Reply("LOCKED", "PROCESSING", 1, List.of()));
    }

    private String value(String sql) {
        return jdbc.sql(sql).query(String.class).single();
    }

    private ResultActions postCheck(StaffActor actor, String token, String reason) throws Exception {
        return mvc.perform(post("/ops/account/manual-checks/{manualCheckId}/rechecks", check)
                .with(as(actor))
                .header("Idempotency-Key", token)
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("reason", reason))));
    }

    private ResultActions runCheck() throws Exception {
        return postCheck(operator, key, REASON);
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray())
                .path("data");
    }

    private void calls(int rentals, int bills) {
        String lockKey = member + ":" + origin;
        verify(rental, times(rentals)).lock(lockKey, new RentalWithdrawalClient.Request(member, origin, accepted));
        verify(billing, times(bills)).lock(lockKey, new BillingWithdrawalClient.Request(member, origin, accepted));
        verifyNoMoreInteractions(rental, billing);
        assertThat(value("SELECT count(*) FROM withdrawal_attempt WHERE result='CLAIMED'"))
                .isEqualTo("0");
        assertThat(value("SELECT check_count FROM withdrawal_request WHERE next_check_at IS NULL"))
                .isEqualTo("10");
        assertThat(events("EV-COM-01")).isOne();
    }

    private void audit(String result) {
        assertThat(jdbc.sql("""
            SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-06'
              AND payload->>'action'='MANUAL_CHECK_RECHECKED' AND payload->>'actorId'=? AND payload->>'targetAccountId'=?
              AND payload->>'manualCheckId'=? AND payload->>'reason'=? AND payload->>'result'=?
            """)
                        .params(operator.id(), member, check, REASON, result)
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-26 A2 API-ACC-75 최초 번호와 접수 시각으로 Rental·Billing 승인 후 한 번만 탈퇴하고 같은 응답을 재사용한다")
    void confirmed() throws Exception {
        var first = data(runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.manualCheckId").value(check))
                .andExpect(jsonPath("$.data.kind").value("WITHDRAWAL_UNRESOLVED"))
                .andExpect(jsonPath("$.data.originRequestId").value(origin))
                .andExpect(jsonPath("$.data.manualCheckStatus").value("CLOSED"))
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.originStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.recheckCount").value(1)));
        now = now.plusSeconds(2);
        assertThat(data(runCheck().andExpect(status().isOk()))).isEqualTo(first);
        postCheck(operator, key, "사유를 다르게 입력")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        postCheck(operator, id(), REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_CLOSED"));
        assertThat(value("SELECT status FROM account WHERE role_code='CITIZEN' AND login_id IS NULL"))
                .isEqualTo("WITHDRAWN");
        assertThat(value("SELECT last_result FROM manual_check WHERE status='CLOSED' AND recheck_count=1"))
                .isEqualTo("CONFIRMED");
        assertThat(events("EV-ACC-04")).isOne();
        assertThat(events("EV-ACC-03")).isZero();
        assertThat(events("EV-ACC-02")).isOne();
        audit("SUCCESS");
        calls(1, 1);
    }

    @ParameterizedTest
    @CsvSource({"CONFIRMED,SENT", "CONFIRMED,FAILED", "RESTORED,SENT", "RESTORED,FAILED"})
    @DisplayName("F-ACC-26 A2 API-ACC-75 완료 응답을 동시에 재조회해도 발송 완료·실패한 통지를 다시 보내지 않는다")
    void readCompletedResult(String result, String delivery) throws Exception {
        boolean confirmed = result.equals("CONFIRMED");
        if (!confirmed) {
            doReturn(ApiResponse.of(new RentalWithdrawalClient.Reply("REJECTED", "FEE_PENDING", false, null)))
                    .when(rental)
                    .lock(anyString(), any());
        }
        var first = data(runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value(result)));
        assertThat(jdbc.sql("""
                UPDATE outbox_event SET status=?, next_attempt_at=NULL,
                    sent_at=CASE WHEN ?='SENT' THEN occurred_at END, attempt_count=?
                WHERE event_type=? AND payload->>'withdrawalRequestId'=?
                """)
                        .params(
                                delivery,
                                delivery,
                                delivery.equals("SENT") ? 1 : 10,
                                confirmed ? "EV-ACC-04" : "EV-ACC-03",
                                origin)
                        .update())
                .isOne();
        String before = value("SELECT jsonb_agg(e ORDER BY event_id) FROM outbox_event e");
        String source = value("SELECT to_jsonb(r) FROM withdrawal_result_replay r");
        now = now.plusSeconds(3600);
        assertThat(ConcurrentCalls.twice(() -> data(runCheck().andExpect(status().isOk()))))
                .allSatisfy(outcome -> {
                    assertThat(outcome.error()).isNull();
                    assertThat(outcome.value()).isEqualTo(first);
                });
        assertThat(value("SELECT jsonb_agg(e ORDER BY event_id) FROM outbox_event e"))
                .isEqualTo(before);
        assertThat(value("SELECT count(*) FROM withdrawal_replay")).isEqualTo("0");
        assertThat(value("SELECT to_jsonb(r) FROM withdrawal_result_replay r")).isEqualTo(source);
        scheduled.execute();
        scheduled.execute();
        assertThat(value("SELECT last_round FROM withdrawal_result_replay")).isEqualTo("2");
        assertThat(value("""
                SELECT count(DISTINCT e.event_id) FROM outbox_event e JOIN withdrawal_result_replay r
                ON e.event_type=r.event_type AND e.payload=r.payload AND e.occurred_at=r.occurred_at
                """)).isEqualTo("2");
        assertThat(data(runCheck().andExpect(status().isOk()))).isEqualTo(first);
        assertThat(events("EV-ACC-03") + events("EV-ACC-04")).isEqualTo(2);
        assertCount(operator, check, "CLOSED", 1);
        calls(1, confirmed ? 1 : 0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-26 A2 Rental·Billing 최종 거절 시 사유를 보존하고 EV-ACC-03과 원복은 한 번만 처리한다")
    void restored(boolean rentalDenied) throws Exception {
        if (rentalDenied)
            doReturn(ApiResponse.of(new RentalWithdrawalClient.Reply("REJECTED", "FEE_PENDING", false, null)))
                    .when(rental)
                    .lock(anyString(), any());
        else
            doReturn(ApiResponse.of(new BillingWithdrawalClient.Reply(
                            "BLOCKED", null, null, List.of(new BillingWithdrawalClient.Block("ARREARS", 1)))))
                    .when(billing)
                    .lock(anyString(), any());
        var first = data(runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("RESTORED"))
                .andExpect(jsonPath("$.data.rejectCode").value(rentalDenied ? "FEE_PENDING" : "PAYMENT_ARREARS"))
                .andExpect(jsonPath("$.data.manualCheckStatus").value("CLOSED")));
        assertThat(data(runCheck().andExpect(status().isOk()))).isEqualTo(first);
        assertThat(value("SELECT status FROM account WHERE role_code='CITIZEN'"))
                .isEqualTo("ACTIVE");
        assertThat(value("SELECT operation FROM session_sync")).isEqualTo("RESTORE");
        assertThat(value("SELECT status FROM withdrawal_request")).isEqualTo("RESTORED");
        assertThat(value("SELECT count(*) FROM withdrawal_cancel_target")).isEqualTo(rentalDenied ? "1" : "2");
        assertThat(events("EV-ACC-03")).isOne();
        assertThat(events("EV-ACC-04")).isZero();
        audit("REJECTED");
        calls(1, rentalDenied ? 0 : 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RENTAL", "BILLING", "NOT_LOCKED", "LATE"})
    @DisplayName("F-ACC-26 A2 무응답·잠금 미확정·3초 경계에 도착한 판정은 열린 채로 남겨 같은 키로 재실행한다")
    void unknown(String service) throws Exception {
        var failure = RemoteCallException.noResponse(service, new IOException());
        switch (service) {
            case "RENTAL" ->
                doThrow(failure).doAnswer(i -> approveRental()).when(rental).lock(anyString(), any());
            case "BILLING" ->
                doThrow(failure).doAnswer(i -> approveBilling()).when(billing).lock(anyString(), any());
            case "NOT_LOCKED" ->
                doReturn(ApiResponse.of(new BillingWithdrawalClient.Reply("NOT_LOCKED", "CANCELED", null, List.of())))
                        .doAnswer(i -> approveBilling())
                        .when(billing)
                        .lock(anyString(), any());
            case "LATE" ->
                doAnswer(i -> {
                            now = now.plusSeconds(3);
                            return approveRental();
                        })
                        .doAnswer(i -> approveRental())
                        .when(rental)
                        .lock(anyString(), any());
            default -> throw new AssertionError();
        }
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.manualCheckStatus").value("OPEN"))
                .andExpect(jsonPath("$.data.originStatus").value("PENDING"));
        audit("HELD");
        assertThat(value("SELECT last_result FROM manual_check WHERE recheck_count=1 AND status='OPEN'"))
                .isEqualTo("UNKNOWN");
        assertThat(value("SELECT status FROM withdrawal_request")).isEqualTo("PENDING");
        assertThat(value("SELECT count(*) FROM idempotency_key WHERE response_status IS NOT NULL"))
                .isEqualTo("0");
        assertThat(events("EV-ACC-04") + events("EV-ACC-03")).isZero();
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.recheckCount").value(2));
        calls(2, service.equals("RENTAL") || service.equals("LATE") ? 1 : 2);
    }

    @Test
    @DisplayName("F-ACC-26 A2·E3 Rental 호출 중 재배정해도 최초 수행자로 Billing까지 진행하고 두 단계 모두 중복을 거절한다")
    void concurrent() throws Exception {
        var next = staff("ACCOUNT_OPERATOR", null, "운영둘");
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(i -> {
                    started.countDown();
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                    return approveRental();
                })
                .when(rental)
                .lock(anyString(), any());
        doAnswer(i -> {
                    postCheck(next, id(), REASON)
                            .andExpect(status().isConflict())
                            .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_IN_PROGRESS"));
                    return approveBilling();
                })
                .when(billing)
                .lock(anyString(), any());
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(this::runCheck);
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                runCheck()
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_IN_PROGRESS"));
                assign.execute(root, check, next.id(), 1, "교대 근무로 변경");
                postCheck(operator, id(), REASON)
                        .andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_NOT_FOUND"));
            } finally {
                release.countDown();
            }
            first.get()
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        }
        assertThat(jdbc.sql("""
            SELECT count(*) FROM withdrawal_attempt WHERE attempt_no=11 AND result='APPROVED'
            AND operator_id=? AND assignment_ref=?
            """)
                        .params(operator.id(), check)
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(value("SELECT assignee_id FROM manual_check WHERE status='CLOSED'"))
                .isEqualTo(next.id());
        audit("SUCCESS");
        calls(1, 1);
    }

    @Test
    @DisplayName("F-ACC-26 E3 다른 경로가 먼저 원복한 탈퇴에 늦은 Rental 승인을 반영하거나 Billing을 호출하지 않는다")
    void alreadyClosed() throws Exception {
        doAnswer(i -> {
                    jdbc.sql("""
                UPDATE withdrawal_request SET status='RESTORED',rental_lock='REJECTED',reject_reason='RENTAL_IN_PROGRESS'
                WHERE withdrawal_id=?
                """).param(origin).update();
                    return approveRental();
                })
                .when(rental)
                .lock(anyString(), any());
        runCheck().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_CLOSED"));
        assertThat(value("SELECT last_result FROM manual_check WHERE status='CLOSED'"))
                .isEqualTo("RESTORED");
        verifyNoInteractions(billing);
        assertThat(events("EV-ACC-04")).isZero();
    }

    @Test
    @DisplayName("F-ACC-26 A2 외부 호출 전 연속 중단된 Rental·Billing 선점은 회수한 회차마다 한 번 센다")
    void interruptedBeforeCall() throws Exception {
        doThrow(RemoteCallException.noResponse("rental", new IOException()))
                .when(rental)
                .lock(anyString(), any());
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("UNKNOWN"));
        interruptTwice(operator, check, REASON, () -> now = now.plusSeconds(8));
        verify(rental, times(1)).lock(anyString(), any());
        verifyNoInteractions(billing);
        doAnswer(i -> {
                    assertCount(operator, check, "OPEN", 3);
                    return approveRental();
                })
                .when(rental)
                .lock(anyString(), any());
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recheckCount").value(4));
        assertCount(operator, check, "CLOSED", 4);
        assertThat(value("SELECT count(*) FROM withdrawal_attempt WHERE attempt_no IN (12,13) AND result='EXPIRED'"))
                .isEqualTo("4");
        audit("SUCCESS");
        calls(2, 1);
    }

    @Test
    @DisplayName("F-ACC-26 A2·E3 동시에 두 선점 행을 회수해도 한 회차만 세고 늦은 Rental 승인은 무시한다")
    void concurrentRecovery() throws Exception {
        doAnswer(i -> {
                    firstStarted.countDown();
                    await(returnLate);
                    return approveRental();
                })
                .doAnswer(i -> {
                    recovered.countDown();
                    await(finishRecovery);
                    return approveRental();
                })
                .when(rental)
                .lock(anyString(), any());
        raceRecovery(this::runCheck, () -> postCheck(operator, id(), REASON), () -> now = now.plusSeconds(8));
        assertCount(operator, check, "CLOSED", 2);
        assertThat(value("SELECT count(*) FROM withdrawal_attempt WHERE attempt_no=11 AND result='EXPIRED'"))
                .isEqualTo("2");
        assertThat(events("EV-ACC-04")).isOne();
        assertThat(events("EV-ACC-03")).isZero();
        audit("SUCCESS");
        calls(2, 1);
    }

    @Test
    @DisplayName("F-ACC-26 A2 감사 저장 실패 시 계정·원 요청·종결·이벤트·응답을 롤백하고 만료된 Billing 선점을 회수한다")
    void rollback() throws Exception {
        doThrow(new IllegalStateException("audit failed"))
                .when(outbox)
                .add(argThat(event -> event.topic().equals("audit-recorded")
                        && event.payload().toString().contains("MANUAL_CHECK_RECHECKED")));
        var token = IdempotencyKey.of(key, RequestActor.user(operator.id()), null, Map.of("manualCheckId", check));
        assertThatThrownBy(() -> recheck.execute(operator, token, check, REASON))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("audit failed");
        assertThat(value("SELECT status FROM account WHERE role_code='CITIZEN'"))
                .isEqualTo("WITHDRAWING");
        assertThat(value("SELECT status FROM withdrawal_request")).isEqualTo("PENDING");
        assertThat(value("SELECT status FROM manual_check WHERE recheck_count=0"))
                .isEqualTo("OPEN");
        assertThat(value("SELECT service FROM withdrawal_attempt WHERE result='CLAIMED'"))
                .isEqualTo("BILLING");
        assertThat(value("SELECT count(*) FROM idempotency_key WHERE response_status IS NOT NULL"))
                .isEqualTo("0");
        assertThat(events("EV-ACC-04") + events("EV-ACC-02")).isZero();
        assertThat(value("SELECT count(*) FROM withdrawal_result_replay")).isEqualTo("0");
        reset(outbox);
        runCheck().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_IN_PROGRESS"));
        assertCount(operator, check, "OPEN", 0);
        now = now.plusSeconds(8);
        rollbackRecovery(operator, check, REASON);
        assertThat(value("SELECT attempt_no FROM withdrawal_attempt WHERE result='CLAIMED'"))
                .isEqualTo("11");
        doAnswer(i -> {
                    assertCount(operator, check, "OPEN", 1);
                    return approveRental();
                })
                .when(rental)
                .lock(anyString(), any());
        var confirmed = data(runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.recheckCount").value(2)));
        assertThat(data(runCheck().andExpect(status().isOk()))).isEqualTo(confirmed);
        assertCount(operator, check, "CLOSED", 2);
        assertThat(value("SELECT result FROM withdrawal_attempt WHERE service='BILLING' AND attempt_no=11"))
                .isEqualTo("EXPIRED");
        assertThat(events("EV-ACC-04")).isOne();
        assertThat(events("EV-ACC-02")).isOne();
        audit("SUCCESS");
        calls(2, 2);
    }
}
