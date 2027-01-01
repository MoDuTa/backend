package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.staff.*;
import com.moduta.account.infra.client.DriverLockClient;
import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** F-ACC-17·25 배송기사 계정 중지와 결과 재확인. PostgreSQL·Redis와 모의 지역 FieldOps. */
class DriverStopIntegrationTest extends StaffIntegrationSupport {
    @Autowired
    StopDriver stop;

    @Autowired
    RecheckDriverStop recheck;

    @Autowired
    FinishTenantChange finish;

    @Autowired
    ChangeDriver change;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    ObjectMapper json;

    @MockitoBean
    DriverLockClient field;

    @MockitoBean
    KafkaTemplate<String, String> kafka;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.moduta.account.application.port.SessionReplica replica;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.moduta.account.domain.SessionStore store;

    @Test
    @DisplayName("F-ACC-17 A1 진행 중인 건을 읽은 직후 첫 요청이 거절돼도 새로 접수하지 않는다")
    void completedBetweenReads() {
        unavailable();
        var pending = request(submission);
        due();
        answer("REJECTED", "ON_DUTY", 0);
        var once = new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(call -> {
                    var state = call.callRealMethod();
                    if (once.compareAndSet(false, true)) recheck.execute();
                    return state;
                })
                .when(store)
                .findDriver("001", driver, false);
        var joined = request(id());
        assertThat(joined.stopRequestId()).isEqualTo(pending.stopRequestId());
        assertThat(joined.status()).isEqualTo("RESTORED");
        verify(field, times(2)).check(any(), any(), any(), any());
    }

    @Test
    @DisplayName("F-ACC-17 B.1 Redis 준비 실패는 접수하지 않고 순번 경합은 다시 준비한다")
    void prepare() throws Exception {
        doThrow(new org.springframework.data.redis.RedisConnectionFailureException("unavailable"))
                .doReturn(false)
                .doCallRealMethod()
                .when(replica)
                .prepare(driver, 2);
        postStop(master, driver, submission, REASON)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));
        verifyNoInteractions(field);
        assertThat(value("SELECT count(*) FROM driver_stop_request")).isEqualTo("0");
        answer("LOCKED", null, 0);
        assertThat(request(submission).status()).isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("F-ACC-25 E2 관할 종료 뒤에는 기한이 지난 요청도 호출하지 않는다")
    void endedBeforeClaim() {
        unavailable();
        request(submission);
        due();
        jdbc.sql("UPDATE tenant_followup SET ended_at=now() WHERE tenant_id='001'")
                .update();
        recheck.execute();
        verify(field).check(any(), any(), any(), any());
    }

    @Test
    @DisplayName("F-ACC-25 B.1 선점 기한을 넘긴 승인은 버리고 다음 회차에 같은 번호로 확인한다")
    void late() {
        unavailable();
        request(submission);
        due();
        doAnswer(inv -> {
                    jdbc.sql("UPDATE driver_stop_request SET claim_until=clock_timestamp()-interval '1 second'")
                            .update();
                    return decision(inv.getArgument(2), "LOCKED", null, 0);
                })
                .when(field)
                .check(any(), any(), any(), any());
        recheck.execute();
        assertThat(request(submission).status()).isEqualTo("PENDING");
        assertThat(events("EV-ACC-02")).isZero();
        due();
        answer("LOCKED", null, 0);
        recheck.execute();
        assertThat(request(submission).status()).isEqualTo("CONFIRMED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FOP_DRIVER_NOT_FOUND", "FOP_STOP_REQUEST_CONFLICT"})
    @DisplayName("F-ACC-25 재확인 중 기사 미발견·요청 충돌이면 남은 회차를 쓰지 않는다")
    void manualOnRetry(String code) {
        unavailable();
        request(submission);
        due();
        doThrow(com.moduta.common.core.error.RemoteCallException.error(
                        "field-ops", code.equals("FOP_DRIVER_NOT_FOUND") ? 404 : 409, code))
                .when(field)
                .check(any(), any(), any(), any());
        recheck.execute();
        manual(1);
        recheck.execute();
        verify(field, times(2)).check(any(), any(), any(), any());
    }

    private StaffActor master;
    private String driver;
    private String submission;
    private static final String REASON = "배송 업무 중지 요청";

    @BeforeEach
    void setup() {
        master = staff("TENANT_MASTER", "001", "담당자");
        driver = staff("DRIVER", "001", "배송기사").id();
        submission = id();
    }

    private StopDriver.Result request(String key) {
        return stop.execute(master, new StopDriver.Command(driver, key, REASON));
    }

    private ResultActions postStop(StaffActor actor, String target, String key, String reason) throws Exception {
        return mvc.perform(post("/admin/account/drivers/{id}/stops", target)
                .with(as(actor))
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("submissionId", key, "reason", reason))));
    }

    private String value(String sql) {
        return jdbc.sql(sql).query(String.class).single();
    }

    private JsonNode cache() {
        return json.readTree(redis.opsForValue().get("account:session:" + driver));
    }

    private void transitions(String last) {
        var rows = jdbc.sql("""
            SELECT payload->>'accountStatus' FROM outbox_event
            WHERE event_type='EV-ACC-05' AND message_key=? AND tenant_id='001'
            ORDER BY (payload->>'accountVersion')::bigint
            """).param(driver).query(String.class).list();
        assertThat(rows).containsExactly("STOPPING", last);
    }

    private void due() {
        jdbc.sql(
                        "UPDATE driver_stop_request SET next_check_at=now()-interval '1 second' WHERE manual_at IS NULL AND status='PENDING'")
                .update();
    }

    private ApiResponse<DriverLockClient.Decision> decision(String id, String result, String code, int count) {
        return ApiResponse.of(new DriverLockClient.Decision(
                id, driver, result, code, "ON_DUTY".equals(code) ? 1 : 0, count, Instant.now()));
    }

    private void answer(String result, String code, int count) {
        doAnswer(inv -> decision(inv.getArgument(2), result, code, count))
                .when(field)
                .check(eq("001"), eq(driver), anyString(), any());
    }

    private void unavailable() {
        doThrow(com.moduta.common.core.error.RemoteCallException.error("field-ops", 503, null))
                .when(field)
                .check(any(), any(), any(), any());
    }

    @Test
    @DisplayName("API-ACC-40 F-ACC-17 승인 시 세션 종료와 상태 통지는 한 번이며 재개 뒤 같은 제출도 최초 결과다")
    void approved() throws Exception {
        answer("LOCKED", null, 0);
        postStop(master, driver, submission, REASON)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.stopReason").value("ADMIN"));
        var receipt = request(submission);
        var id = receipt.stopRequestId();
        verify(field).check("001", driver, id, new DriverLockClient.Request(id, "LOCK_CHECK"));
        verifyNoInteractions(tenant);
        assertThat(cache().path("result").asString()).isEqualTo("BLOCKED");
        assertThat(value("SELECT payload->>'reason' FROM outbox_event WHERE event_type='EV-ACC-02'"))
                .isEqualTo("STOP_CONFIRMED");
        assertThat(
                        value(
                                "SELECT payload->>'stopRequestId' FROM outbox_event WHERE event_type='EV-ACC-05' AND payload->>'accountStatus'='STOPPED'"))
                .isEqualTo(id);
        transitions("STOPPED");
        mvc.perform(get("/admin/account/drivers/{id}/stop-result", driver).with(as(master)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stopRequestId").value(id))
                .andExpect(jsonPath("$.data.stopReason").value("ADMIN"));
        postStop(master, driver, id(), REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_STATE_NOT_ALLOWED"));
        change.execute(master, driver, new ChangeDriver.Resume(id));
        assertThat(request(submission)).isEqualTo(receipt);
        assertThat(value("SELECT status FROM account WHERE role_code='DRIVER'")).isEqualTo("ACTIVE");
        verifyNoMoreInteractions(field);
    }

    @Test
    @DisplayName("F-ACC-17 E1·E2 관할 밖 기사, 권한 없는 관리자, 잘못된 입력과 종료된 관할은 접수하지 않는다")
    void deny() throws Exception {
        postStop(master, staff("DRIVER", "002", "다른기사").id(), submission, REASON)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_NOT_FOUND"));
        postStop(staff("TENANT_GENERAL", "001", "일반"), driver, submission, REASON)
                .andExpect(status().isForbidden());
        postStop(master, driver, "bad", REASON).andExpect(status().isBadRequest());
        postStop(master, driver, submission, "짧음").andExpect(status().isBadRequest());
        postStop(master, driver, submission, "가".repeat(201)).andExpect(status().isBadRequest());
        jdbc.sql("UPDATE tenant_followup SET ended_at=now() WHERE tenant_id='001'")
                .update();
        postStop(master, driver, submission, REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_TERMINATED"));
        verifyNoInteractions(field, tenant);
        assertThat(value("SELECT count(*) FROM driver_stop_request")).isEqualTo("0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"LOADED", "ON_DUTY", "OTHER_LOCK"})
    @DisplayName("F-ACC-17 E3 즉시 거절은 원래 세션을 복원하고 LOADED일 때만 대수를 남기며 알리지 않는다")
    void rejected(String code) {
        answer("REJECTED", code, code.equals("OTHER_LOCK") ? 0 : 3);
        var result = request(submission);
        assertThat(result.status()).isEqualTo("RESTORED");
        assertThat(result.rejectReason()).isEqualTo(code);
        assertThat(result.loadCount()).isEqualTo("LOADED".equals(code) ? 3 : null);
        assertThat(request(submission)).isEqualTo(result);
        assertThat(cache().path("sessionType").asString()).isEqualTo("NORMAL");
        assertThat(events("EV-ACC-09") + events("EV-ACC-02")).isZero();
        transitions("ACTIVE");
    }

    @Test
    @DisplayName("F-ACC-17 A1·E4 동시 제출은 같은 요청에 연결하고 다른 기사·사유는 거절한다")
    void overlap() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(inv -> {
                    entered.countDown();
                    assertThat(release.await(6, TimeUnit.SECONDS)).isTrue();
                    return decision(inv.getArgument(2), "LOCKED", null, 0);
                })
                .when(field)
                .check(any(), any(), any(), any());
        String second = id();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> request(submission));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                var other = pool.submit(() -> request(second)).get(2, TimeUnit.SECONDS);
                assertThat(other.status()).isEqualTo("PENDING");
                assertThat(request(submission)).isEqualTo(other);
            } finally {
                release.countDown();
            }
            assertThat(first.get().status()).isEqualTo("CONFIRMED");
            assertThat(request(second)).isEqualTo(first.get());
        }
        postStop(master, driver, second, "다른 중지 사유")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        postStop(master, staff("DRIVER", "001", "동료").id(), submission, REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        verify(field, times(1)).check(any(), any(), any(), any());
        assertThat(value("SELECT count(*) FROM driver_stop_submission")).isEqualTo("2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-17 P1·F-ACC-25 기존 세션은 최초 변경 전만 로그아웃 전용이며 중복 재확인에도 늦은 거절을 한 번 알린다")
    void delayed(boolean temporary) throws Exception {
        if (temporary)
            jdbc.sql(
                            "UPDATE account SET is_change_required=true,temporary_expires_at=now()+interval '1 hour' WHERE role_code='DRIVER'")
                    .update();
        unavailable();
        var pending = request(submission);
        assertThat(pending.status()).isEqualTo("PENDING");
        assertThat(cache().path("sessionType").asString()).isEqualTo("PROCESSING_RESTRICTED");
        assertThat(cache().path("isLogoutOnly").asBoolean()).isEqualTo(temporary);
        assertThat(
                        value(
                                "SELECT (next_check_at BETWEEN sent_at+interval '5 seconds' AND first_deadline+interval '5 seconds')::text FROM driver_stop_request"))
                .isEqualTo("true");
        recheck.execute();
        answer("REJECTED", "LOADED", 4);
        due();
        race();
        assertThat(request(submission).loadCount()).isEqualTo(4);
        assertThat(cache().path("sessionType").asString()).isEqualTo(temporary ? "FIRST_CHANGE_RESTRICTED" : "NORMAL");
        verify(field, times(2))
                .check(
                        "001",
                        driver,
                        pending.stopRequestId(),
                        new DriverLockClient.Request(pending.stopRequestId(), "LOCK_CHECK"));
        assertThat(events("EV-ACC-09")).isOne();
        var payload = json.readTree(value("SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-09'"));
        assertThat(payload.path("requesterId").asString()).isEqualTo(master.id());
        assertThat(payload.path("causeId").asString()).isEqualTo(pending.stopRequestId());
        assertThat(payload.at("/params/loadCount").asInt()).isEqualTo(4);
    }

    private void race() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CyclicBarrier(2);
            Callable<Void> run = () -> {
                start.await(3, TimeUnit.SECONDS);
                recheck.execute();
                return null;
            };
            var a = pool.submit(run);
            var b = pool.submit(run);
            a.get(8, TimeUnit.SECONDS);
            b.get(8, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("F-ACC-25 두 처리자가 승인 결과를 재확인해도 중지와 세션 종료는 한 번이다")
    void confirmOnce() throws Exception {
        unavailable();
        var first = request(submission);
        due();
        answer("LOCKED", null, 0);
        race();
        assertThat(request(submission).stopReason()).isEqualTo("ADMIN");
        assertThat(events("EV-ACC-02")).isOne();
        transitions("STOPPED");
        verify(field, times(2))
                .check(
                        "001",
                        driver,
                        first.stopRequestId(),
                        new DriverLockClient.Request(first.stopRequestId(), "LOCK_CHECK"));
    }

    @Test
    @DisplayName("F-ACC-25 E1 10회까지 지정한 간격을 지키고 마지막 미확정은 미배정 건과 ROOT 경보를 한 번만 남긴다")
    void exhausted() throws Exception {
        unavailable();
        var first = request(submission);
        for (int i = 1; i <= 10; i++) {
            due();
            race();
            assertThat(value("SELECT check_count FROM driver_stop_request")).isEqualTo("" + i);
            if (i < 10) {
                int seconds = i == 1 ? 60 : i == 2 ? 300 : 900;
                assertThat(jdbc.sql(
                                        "SELECT extract(epoch FROM next_check_at-clock_timestamp()) FROM driver_stop_request")
                                .query(Double.class)
                                .single())
                        .isBetween(seconds - 5.0, seconds + 0.1);
            }
        }
        recheck.execute();
        assertThat(request(submission)).isEqualTo(first);
        verify(field, times(11))
                .check(
                        "001",
                        driver,
                        first.stopRequestId(),
                        new DriverLockClient.Request(first.stopRequestId(), "LOCK_CHECK"));
        manual(10);
    }

    private void manual(int count) {
        assertThat(
                        value(
                                "SELECT count(*) FROM manual_check WHERE kind='DRIVER_STOP_UNRESOLVED' AND status='OPEN' AND assignee_id IS NULL"))
                .isEqualTo("1");
        assertThat(
                        value(
                                "SELECT a.status FROM account a JOIN driver_stop_request r ON r.driver_id=a.account_id WHERE a.role_code='DRIVER'"))
                .isEqualTo("STOPPING");
        assertThat(events("EV-COM-01")).isOne();
        assertThat(value("""
            SELECT payload->'params'->>'checkCount' FROM outbox_event e JOIN driver_stop_request r ON r.alert_event_id=e.event_id
            JOIN manual_check m ON m.stop_id=r.stop_id AND m.tenant_id=r.tenant_id
            WHERE e.message_key=r.stop_id AND payload->>'target'='ROOT' AND payload->>'alertType'='ACC_DRIVER_STOP_UNRESOLVED'
              AND e.tenant_id=r.tenant_id AND payload #>> '{params,tenantId}'=r.tenant_id
              AND r.manual_at IS NOT NULL AND r.next_check_at IS NULL AND r.claim_id IS NULL
            """)).isEqualTo("" + count);
    }

    @Test
    @DisplayName("F-ACC-25 E1 기사 중지 ROOT 경보의 릴레이 봉투와 본문은 원 요청의 관할과 번호를 유지한다")
    void relayHandoff(@Autowired ApplicationContext context) {
        var otherMaster = staff("TENANT_MASTER", "002", "담당자");
        var otherDriver = staff("DRIVER", "002", "배송기사").id();
        doThrow(com.moduta.common.core.error.RemoteCallException.error("field-ops", 409, "FOP_STOP_REQUEST_CONFLICT"))
                .when(field)
                .check(any(), any(), any(), any());
        var command = new StopDriver.Command(otherDriver, submission, REASON);
        var first = stop.execute(otherMaster, command);
        assertThat(stop.execute(otherMaster, command)).isEqualTo(first);
        manual(0);
        String event = value("SELECT alert_event_id FROM driver_stop_request WHERE tenant_id='002'");
        var payload = json.readTree(value("SELECT payload::text FROM outbox_event WHERE event_type='EV-COM-01'"));
        assertThat(payload.path("causeId").asString()).isEqualTo(first.stopRequestId());
        assertThat(payload.path("businessId").asString()).isEqualTo(first.stopRequestId());
        assertThat(payload.path("params"))
                .isEqualTo(json.valueToTree(Map.of("tenantId", "002", "driverId", otherDriver, "checkCount", 0)));

        // DB와 JVM 시계 차이와 무관하게 이번 경보를 발송 대상으로 만든다.
        jdbc.sql("UPDATE outbox_event SET next_attempt_at='epoch' WHERE event_id=?::uuid")
                .param(event)
                .update();
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        var relay = context.getBean("outboxRelay");
        ReflectionTestUtils.invokeMethod(relay, "relay");
        ReflectionTestUtils.invokeMethod(relay, "relay");
        var sent = ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("central.account.ops-alert-requested"), eq(first.stopRequestId()), sent.capture());
        var envelope = json.readTree(sent.getValue());
        assertThat(envelope.path("eventId").asString()).isEqualTo(event);
        assertThat(envelope.path("eventType").asString()).isEqualTo("EV-COM-01");
        assertThat(envelope.path("schemaVersion").asInt()).isOne();
        assertThat(envelope.path("tenantId").asString()).isEqualTo("002");
        assertThat(envelope.path("payload")).isEqualTo(payload);
    }

    @Test
    @DisplayName("F-ACC-25 E1 수동 확인 건 저장 실패 시 이관과 앞서 기록한 ROOT 경보도 롤백한다")
    void failedHandoff() {
        unavailable();
        var first = request(submission);
        assertThatThrownBy(() -> jdbc.sql(
                                "SELECT handoff_driver_stop(?,?,'central.account.ops-alert-requested','{}'::jsonb,NULL)")
                        .params(first.stopRequestId(), numbers.nextUuid())
                        .query(Boolean.class)
                        .single())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("manual_check_id");
        assertThat(value("""
            SELECT stop_id FROM driver_stop_request WHERE status='PENDING' AND manual_at IS NULL
              AND alert_event_id IS NULL AND next_check_at IS NOT NULL
            """)).isEqualTo(first.stopRequestId());
        assertThat(events("EV-COM-01")).isZero();
        assertThat(value("SELECT count(*) FROM manual_check")).isEqualTo("0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FOP_DRIVER_NOT_FOUND", "FOP_STOP_REQUEST_CONFLICT"})
    @DisplayName("API-FOP-35 기사 미발견·요청 충돌은 즉시 수동 대상으로 전환하고 자동 호출을 멈춘다")
    void manualError(String code) {
        doThrow(com.moduta.common.core.error.RemoteCallException.error(
                        "field-ops", code.equals("FOP_DRIVER_NOT_FOUND") ? 404 : 409, code))
                .when(field)
                .check(any(), any(), any(), any());
        assertThat(request(submission).status()).isEqualTo("PENDING");
        manual(0);
        recheck.execute();
        verify(field).check(any(), any(), any(), any());
    }

    @Test
    @DisplayName("F-ACC-25 만료된 선점은 한 회로 마감하고 10번째 선점 만료는 호출 없이 수동 이관한다")
    void restart() throws Exception {
        unavailable();
        request(submission);
        jdbc.sql("""
            UPDATE driver_stop_request SET claim_id='expired',claim_until=now()-interval '1 second',
            check_count=1,next_check_at=now()-interval '4 seconds'
            """).update();
        race();
        assertThat(value("SELECT check_count FROM driver_stop_request WHERE claim_id IS NULL AND next_check_at>now()"))
                .isEqualTo("1");
        jdbc.sql("""
            UPDATE driver_stop_request SET claim_id='expired',claim_until=now()-interval '1 second',
            check_count=10,next_check_at=now()-interval '4 seconds'
            """).update();
        race();
        manual(10);
        verify(field).check(any(), any(), any(), any());
    }

    @Test
    @DisplayName("F-ACC-25 E2 운영 종료가 먼저 닫은 중지는 늦은 거절로 원복하거나 통지하지 않는다")
    void ended() {
        unavailable();
        request(submission);
        due();
        doAnswer(inv -> {
                    jdbc.sql("""
                UPDATE tenant_followup SET ended_at=now(),pending_work='{"closing":true,"attempts":0}'::jsonb
                WHERE tenant_id='001'
                """).update();
                    finish.execute("001", false);
                    return decision(inv.getArgument(2), "REJECTED", "OTHER_LOCK", 0);
                })
                .when(field)
                .check(any(), any(), any(), any());
        recheck.execute();
        recheck.execute();
        assertThat(
                        value(
                                "SELECT confirmed_reason FROM driver_stop_request WHERE status='CONFIRMED' AND claim_id IS NULL"))
                .isEqualTo("TERMINATED");
        assertThat(value("SELECT stop_reason FROM account WHERE role_code='DRIVER'"))
                .isEqualTo("TERMINATED");
        assertThat(events("EV-ACC-02")).isOne();
        transitions("STOPPED");
        assertThat(events("EV-ACC-09")).isZero();
        assertThat(cache().path("result").asString()).isEqualTo("BLOCKED");
    }

    @Test
    @DisplayName("S5 RELEASED와 잘못된 요청 번호는 원복하지 않고 처리 중 안내 전 중단됐다면 재기동 뒤 거절도 알리지 않는다")
    void interrupted() {
        answer("RELEASED", null, 0);
        assertThat(request(submission).status()).isEqualTo("PENDING");
        due();
        doReturn(decision(id(), "LOCKED", null, 0)).when(field).check(any(), any(), any(), any());
        recheck.execute();
        assertThat(value("SELECT status FROM driver_stop_request")).isEqualTo("PENDING");
        jdbc.sql("UPDATE driver_stop_request SET pending_response_at=NULL").update();
        due();
        answer("REJECTED", "ON_DUTY", 0);
        recheck.execute();
        assertThat(request(submission).status()).isEqualTo("RESTORED");
        assertThat(events("EV-ACC-09")).isZero();
    }
}
