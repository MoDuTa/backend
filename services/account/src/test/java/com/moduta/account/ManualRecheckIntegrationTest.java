package com.moduta.account;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.manualcheck.AssignManualCheck;
import com.moduta.account.application.staff.*;
import com.moduta.account.infra.client.DriverLockClient;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.event.outbox.Outbox;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-25 배송기사 계정 중지 결과 재확인 A1. 실제 S5의 수동 이관부터 API-ACC-75까지 검증한다. */
class ManualRecheckIntegrationTest extends ManualRecheckSupport {
    static final String REASON = "현장 응답 복구 확인";

    @Autowired
    StopDriver stop;

    @Autowired
    AssignManualCheck assign;

    @Autowired
    FinishTenantChange finish;

    @Autowired
    JsonMapper json;

    @MockitoBean
    DriverLockClient field;

    @MockitoSpyBean
    Outbox outbox;

    StaffActor root;
    StaffActor operator;
    String driver;
    String origin;
    String check;
    String key;

    @BeforeEach
    void handoff() {
        root = staff("ROOT", null, "최고관리");
        operator = staff("ACCOUNT_OPERATOR", null, "운영하나");
        var master = staff("TENANT_MASTER", "001", "관리자");
        driver = staff("DRIVER", "001", "배송기사").id();
        key = id();
        doThrow(RemoteCallException.error("field-ops", 404, "FOP_DRIVER_NOT_FOUND"))
                .when(field)
                .check(any(), any(), any(), any());
        origin = stop.execute(master, new StopDriver.Command(driver, id(), "중지 요청 확인"))
                .stopRequestId();
        check = value("SELECT manual_check_id FROM manual_check");
        reset(field);
    }

    private void assigned() {
        assign.execute(root, check, operator.id(), 0, "처리 담당 배정");
    }

    private String value(String sql) {
        return jdbc.sql(sql).query(String.class).single();
    }

    private ResultActions request(StaffActor actor, String id, String token, String reason) throws Exception {
        return mvc.perform(post("/ops/account/manual-checks/{manualCheckId}/rechecks", id)
                .with(as(actor))
                .header("Idempotency-Key", token)
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("reason", reason))));
    }

    private ResultActions runCheck() throws Exception {
        return request(operator, check, key, REASON);
    }

    private JsonNode data(ResultActions response) throws Exception {
        return json.readTree(response.andReturn().getResponse().getContentAsByteArray())
                .path("data");
    }

    private ApiResponse<DriverLockClient.Decision> decision(boolean locked) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        return ApiResponse.of(new DriverLockClient.Decision(
                origin,
                driver,
                locked ? "LOCKED" : "REJECTED",
                locked ? null : "LOADED",
                0,
                locked ? 0 : 2,
                Instant.now()));
    }

    private void called(int count) {
        verify(field, times(count)).check("001", driver, origin, new DriverLockClient.Request(origin, "LOCK_CHECK"));
        verifyNoMoreInteractions(field);
    }

    private void audit(String result) {
        assertThat(jdbc.sql("""
          SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-06' AND tenant_id='001'
          AND payload->>'action'='MANUAL_CHECK_RECHECKED' AND payload->>'manualCheckId'=?
          AND payload->>'actorId'=? AND payload->>'targetAccountId'=? AND payload->>'reason'=? AND payload->>'result'=?
          """)
                        .params(check, operator.id(), driver, REASON, result)
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-25 A1 API-ACC-75 확정과 최종 거절은 S5 상태·이벤트·감사를 한 번만 반영하고 최초 응답을 재사용한다")
    void decided(boolean locked) throws Exception {
        assigned();
        doAnswer(inv -> decision(locked)).when(field).check(any(), any(), any(), any());
        String outcome = locked ? "CONFIRMED" : "RESTORED";
        var first = data(runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.manualCheckId").value(check))
                .andExpect(jsonPath("$.data.kind").value("DRIVER_STOP_UNRESOLVED"))
                .andExpect(jsonPath("$.data.originRequestId").value(origin))
                .andExpect(jsonPath("$.data.manualCheckStatus").value("CLOSED"))
                .andExpect(jsonPath("$.data.result").value(outcome))
                .andExpect(jsonPath("$.data.originStatus").value(outcome))
                .andExpect(jsonPath("$.data.checkedAt").isString())
                .andExpect(jsonPath("$.data.recheckCount").value(1)));
        if (locked) assertThat(first.path("rejectCode").isNull()).isTrue();
        else assertThat(first.path("rejectCode").asString()).isEqualTo("LOADED");
        assertThat(data(runCheck().andExpect(status().isOk()))).isEqualTo(first);
        request(operator, check, key, "다른 사유로 재확인")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        request(operator, id(), key, REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        request(operator, check, id(), REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_CLOSED"));
        assertThat(value("SELECT status FROM account WHERE role_code='DRIVER'"))
                .isEqualTo(locked ? "STOPPED" : "ACTIVE");
        assertThat(value("SELECT status FROM driver_stop_request WHERE check_count=0 AND claim_id IS NULL"))
                .isEqualTo(outcome);
        assertThat(value("SELECT last_result FROM manual_check WHERE status='CLOSED' AND recheck_count=1"))
                .isEqualTo(outcome);
        assertThat(events("EV-ACC-05")).isEqualTo(2);
        assertThat(events("EV-ACC-09")).isEqualTo(locked ? 0 : 1);
        audit(locked ? "SUCCESS" : "REJECTED");
        called(1);
    }

    @Test
    @DisplayName("F-ACC-25 A1 무응답·요청 충돌은 경보와 자동 횟수를 늘리지 않고 같은 키로 다시 실행한다")
    void unknown() throws Exception {
        assigned();
        doThrow(RemoteCallException.error("field-ops", 503, null))
                .doThrow(RemoteCallException.error("field-ops", 409, "FOP_STOP_REQUEST_CONFLICT"))
                .doAnswer(inv -> decision(true))
                .when(field)
                .check(any(), any(), any(), any());
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.originStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.rejectCode").value(nullValue()))
                .andExpect(jsonPath("$.data.manualCheckStatus").value("OPEN"))
                .andExpect(jsonPath("$.data.recheckCount").value(1));
        audit("HELD");
        assertThat(
                        value(
                                "SELECT status FROM driver_stop_request WHERE check_count=0 AND claim_id IS NULL AND next_check_at IS NULL"))
                .isEqualTo("PENDING");
        assertThat(value("SELECT last_result FROM manual_check WHERE status='OPEN' AND recheck_count=1"))
                .isEqualTo("UNKNOWN");
        assertThat(value("SELECT count(*) FROM idempotency_key WHERE response_status IS NOT NULL"))
                .isEqualTo("0");
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("UNKNOWN"));
        assertThat(events("EV-COM-01")).isOne();
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.recheckCount").value(3));
        called(3);
    }

    @Test
    @DisplayName("F-ACC-25 E3 미존재·미배정·다른 담당자는 같은 404로 숨기고 키와 사유를 검증한다")
    void denied() throws Exception {
        request(operator, id(), id(), REASON)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_NOT_FOUND"));
        runCheck().andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_NOT_FOUND"));
        assigned();
        request(staff("ACCOUNT_OPERATOR", null, "운영둘"), check, id(), REASON)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_NOT_FOUND"));
        request(operator, check, "a".repeat(81), REASON).andExpect(status().isBadRequest());
        request(operator, check, " ", REASON).andExpect(status().isBadRequest());
        for (var reason : new String[] {
            "네글자만", "가".repeat(201), "생년월일 20000101", "토큰 " + id(), "비밀번호 " + id(), "이름은 예시회원 확인", "토큰은 " + id()
        }) {
            request(operator, check, id(), reason).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(field);
    }

    @Test
    @DisplayName("F-ACC-25 A1·E3 실행 중에는 중복을 거절하고 재배정 뒤에도 처음 수행자의 판정과 감사를 반영한다")
    void concurrent() throws Exception {
        assigned();
        var next = staff("ACCOUNT_OPERATOR", null, "운영둘");
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(inv -> {
                    started.countDown();
                    assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                    return decision(true);
                })
                .when(field)
                .check(any(), any(), any(), any());
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(this::runCheck);
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                runCheck()
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_IN_PROGRESS"));
                assign.execute(root, check, next.id(), 1, "업무 담당 변경");
                request(next, check, id(), REASON)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_IN_PROGRESS"));
            } finally {
                release.countDown();
            }
            first.get()
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        }
        assertThat(value("SELECT assignee_id FROM manual_check WHERE status='CLOSED'"))
                .isEqualTo(next.id());
        audit("SUCCESS");
        runCheck().andExpect(status().isNotFound());
        called(1);
    }

    @Test
    @DisplayName("F-ACC-25 E2 운영 종료로 마감한 뒤 수동 재확인을 요청하면 FieldOps를 부르지 않는다")
    void closedBeforeCall() throws Exception {
        assigned();
        jdbc.sql("""
            UPDATE tenant_followup SET ended_at=now(),pending_work='{"closing":true,"attempts":0}'::jsonb WHERE tenant_id='001'
            """).update();
        finish.execute("001", false);
        runCheck().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_CLOSED"));
        verifyNoInteractions(field);
        assertThat(value("SELECT recheck_count FROM manual_check WHERE status='CLOSED'"))
                .isEqualTo("0");
    }

    @Test
    @DisplayName("F-ACC-25 A1 수동 확인 중 기사 미발견도 미확정으로 남기고 이관 경보는 다시 보내지 않는다")
    void missingDriver() throws Exception {
        assigned();
        doThrow(RemoteCallException.error("field-ops", 404, "FOP_DRIVER_NOT_FOUND"))
                .when(field)
                .check(any(), any(), any(), any());
        request(operator, check, "k".repeat(80), "가".repeat(200))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.manualCheckStatus").value("OPEN"));
        assertThat(events("EV-COM-01")).isOne();
        called(1);
    }

    @Test
    @DisplayName("F-ACC-25 E2 운영 종료가 먼저 종결한 뒤 도착한 거절은 계정을 복원하지 않는다")
    void closedDuringCall() throws Exception {
        assigned();
        doAnswer(inv -> {
                    jdbc.sql("""
                UPDATE tenant_followup SET ended_at=now(),pending_work='{"closing":true,"attempts":0}'::jsonb WHERE tenant_id='001'
                """).update();
                    finish.execute("001", false);
                    return decision(false);
                })
                .when(field)
                .check(any(), any(), any(), any());
        runCheck().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_CLOSED"));
        assertThat(value("SELECT confirmed_reason FROM driver_stop_request")).isEqualTo("TERMINATED");
        assertThat(value("SELECT status FROM manual_check")).isEqualTo("CLOSED");
        assertThat(events("EV-ACC-09")).isZero();
        called(1);
    }

    @Test
    @DisplayName("F-ACC-25 A1 외부 호출 전 연속 중단된 회차는 회수 커밋 때마다 한 번 세고 이전 결과를 유지한다")
    void interruptedBeforeCall() throws Exception {
        assigned();
        doThrow(RemoteCallException.error("field-ops", 503, null)).when(field).check(any(), any(), any(), any());
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("UNKNOWN"));
        interruptTwice(
                operator,
                check,
                REASON,
                () -> jdbc.sql("UPDATE driver_stop_request SET claim_until=now()-interval '1 second'")
                        .update());
        called(1);
        doAnswer(inv -> {
                    assertCount(operator, check, "OPEN", 3);
                    return decision(true);
                })
                .when(field)
                .check(any(), any(), any(), any());
        runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recheckCount").value(4));
        assertCount(operator, check, "CLOSED", 4);
        audit("SUCCESS");
        called(2);
    }

    @Test
    @DisplayName("F-ACC-25 A1·E3 동시에 만료 선점을 회수하면 하나만 실행하고 이전 거절은 반영하지 않는다")
    void concurrentRecovery() throws Exception {
        assigned();
        doAnswer(inv -> {
                    firstStarted.countDown();
                    await(returnLate);
                    return decision(false);
                })
                .doAnswer(inv -> {
                    recovered.countDown();
                    await(finishRecovery);
                    return decision(true);
                })
                .when(field)
                .check(any(), any(), any(), any());
        raceRecovery(
                this::runCheck,
                () -> request(operator, check, id(), REASON),
                () -> jdbc.sql("UPDATE driver_stop_request SET claim_until=now()-interval '1 second'")
                        .update());
        assertCount(operator, check, "CLOSED", 2);
        assertThat(events("EV-ACC-05")).isEqualTo(2);
        assertThat(events("EV-ACC-09")).isZero();
        audit("SUCCESS");
        called(2);
    }

    @Test
    @DisplayName("F-ACC-25 A1 감사 저장 실패 시 원 요청·계정·종결·이벤트·확정 응답을 롤백하고 선점 만료 뒤 다시 실행한다")
    void rollback() throws Exception {
        assigned();
        doAnswer(inv -> decision(false)).when(field).check(any(), any(), any(), any());
        doThrow(new IllegalStateException("audit failed"))
                .when(outbox)
                .add(argThat(e -> e.topic().equals("audit-recorded")));
        var token = IdempotencyKey.of(key, RequestActor.user(operator.id()), null, Map.of("manualCheckId", check));
        assertThatThrownBy(() -> recheck.execute(operator, token, check, REASON))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("audit failed");
        assertThat(value("SELECT status FROM account WHERE role_code='DRIVER'")).isEqualTo("STOPPING");
        assertThat(value("SELECT status FROM driver_stop_request WHERE claim_id IS NOT NULL"))
                .isEqualTo("PENDING");
        assertThat(value("SELECT status FROM manual_check WHERE recheck_count=0"))
                .isEqualTo("OPEN");
        assertThat(value("SELECT count(*) FROM idempotency_key WHERE response_status IS NOT NULL"))
                .isEqualTo("0");
        assertThat(events("EV-ACC-05")).isOne();
        assertThat(events("EV-ACC-09")).isZero();
        reset(outbox);
        assertCount(operator, check, "OPEN", 0);
        jdbc.sql("UPDATE driver_stop_request SET claim_until=now()-interval '1 second'")
                .update();
        String expired = value("SELECT claim_id FROM driver_stop_request");
        rollbackRecovery(operator, check, REASON);
        assertThat(value("SELECT claim_id FROM driver_stop_request")).isEqualTo(expired);
        doAnswer(inv -> {
                    assertCount(operator, check, "OPEN", 1);
                    return decision(false);
                })
                .when(field)
                .check(any(), any(), any(), any());
        var restored = data(runCheck()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("RESTORED"))
                .andExpect(jsonPath("$.data.recheckCount").value(2)));
        assertThat(data(runCheck().andExpect(status().isOk()))).isEqualTo(restored);
        assertCount(operator, check, "CLOSED", 2);
        assertThat(value("SELECT check_count FROM driver_stop_request")).isEqualTo("0");
        assertThat(events("EV-ACC-05")).isEqualTo(2);
        assertThat(events("EV-ACC-09")).isOne();
        audit("REJECTED");
        called(2);
    }
}
