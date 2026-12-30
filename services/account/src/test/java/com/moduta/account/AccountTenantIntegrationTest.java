package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.session.*;
import com.moduta.account.application.session.dto.LoginAdminCommand;
import com.moduta.account.application.staff.*;
import com.moduta.account.domain.*;
import com.moduta.account.infra.event.consume.TenantChangeHandler;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.web.user.CurrentUser;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-ACC-21·22·23·28 실제 DB·Redis, 모의 Tenant 원본과 서명 발급자. */
class AccountTenantIntegrationTest extends StaffIntegrationSupport {
    @Autowired
    TenantChangeHandler handler;

    @Autowired
    ReconcileAccountTenants reconcile;

    @Autowired
    JsonMapper json;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    PersonalData data;

    private static final String TIME = "2026-12-20T09:00:00+09:00";

    @DynamicPropertySource
    static void billingKey(DynamicPropertyRegistry r) {
        r.add("moduta.account.user-verify-key", () -> BillingTokenFixture.KEY);
    }

    private ObjectNode change(String state, long latest, long applied) {
        var node = json.createObjectNode()
                .put("tenantId", "001")
                .put("changeType", latest == applied ? "APPLY" : "SCHEDULE")
                .put("operationStatus", state)
                .put("appliedAt", TIME)
                .put("latestChangeNo", latest)
                .put("changeNo", latest)
                .put("appliedNo", applied);
        if (latest == applied) node.put("previousAppliedNo", applied - 1);
        if (state.equals("ENDED")) node.put("endedAt", TIME);
        node.putObject("flags")
                .put("isAccountManageAllowed", !Set.of("REGISTERED", "ENDED").contains(state));
        return node;
    }

    private EventEnvelope event(ObjectNode payload) {
        return new EventEnvelope(UUID.randomUUID(), "EV-TNT-02", 1, OffsetDateTime.now(ZoneOffset.UTC), "001", payload);
    }

    private String value(String query) {
        return jdbc.sql(query).query(String.class).single();
    }

    @Test
    @DisplayName("F-ACC-23 E1 예정·교체·취소보다 늦은 준비 적용으로 현재 세션만 승격하고 재개로 최초 개시를 바꾸지 않는다")
    void ordered() {
        var master = staff("TENANT_MASTER", "001", "담당자");
        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=false").update();
        jdbc.sql("INSERT INTO migration_agency(tenant_id,legacy_org_id) VALUES ('001','org')")
                .update();
        handler.handle(event(change("ACTIVE", 4, 3)));
        handler.handle(event(change("ACTIVE", 5, 3).put("changeType", "REPLACE")));
        handler.handle(event(change("ACTIVE", 6, 3).put("changeType", "CANCEL")));
        assertThat(value("SELECT latest_no||':'||applied_no||':'||is_ready_confirmed FROM tenant_followup"))
                .isEqualTo("6:1:false");
        var ready = event(change("READY", 2, 2));
        handler.handle(ready);
        handler.handle(ready);
        assertThat(value("SELECT latest_no||':'||applied_no||':'||is_ready_confirmed FROM tenant_followup"))
                .isEqualTo("6:2:true");
        var cache = json.readTree(redis.opsForValue().get("account:session:" + master.id()));
        assertThat(cache.path("sessionType").asString()).isEqualTo("NORMAL");
        assertThat(cache.path("sessionId").asString()).isEqualTo(master.sessionId());
        assertThat(cache.path("sessionVersion").asLong()).isEqualTo(1);
        handler.handle(event(change("ACTIVE", 3, 3)));
        handler.handle(event(change("PAUSED", 7, 7)));
        handler.handle(event(change("ACTIVE", 8, 8).put("appliedAt", "2026-12-22T10:00:00Z")));
        assertThat(
                        value(
                                "SELECT (service_opened_at='2026-12-20 00:00Z' AND retention_until=service_opened_at+interval '3 years')::text FROM tenant_followup JOIN migration_agency USING(tenant_id)"))
                .isEqualTo("true");
        assertThat(value("SELECT count(*) FROM session_sync")).isEqualTo("1");
    }

    @Test
    @DisplayName("F-ACC-23 E3 잘못된 봉투를 거절하고 재개와 구분할 수 없는 개시 시각은 같은 적용 번호의 원본으로 복구한다")
    void daily() {
        staff("TENANT_MASTER", "001", "담당자");
        assertThatThrownBy(() -> handler.handle(event(change("READY", 2, 2).put("tenantId", "002"))))
                .isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> handler.handle(event(change("ENDED", 3, 3).putNull("endedAt"))))
                .isInstanceOf(UnreadableEventException.class);
        handler.handle(event(change("ACTIVE", 8, 8)));
        assertThat(value("SELECT (service_opened_at IS NULL)::text FROM tenant_followup"))
                .isEqualTo("true");
        when(tenant.latest("001"))
                .thenReturn(ApiResponse.of(change("ACTIVE", 9, 8).put("firstActivatedAt", TIME)));
        reconcile.execute(true);
        assertThat(
                        value(
                                "SELECT latest_no||':'||applied_no||':'||(service_opened_at='2026-12-20 00:00Z') FROM tenant_followup"))
                .isEqualTo("9:8:true");
    }

    private void request(StaffActor driver, boolean pending) {
        jdbc.sql("UPDATE account SET status=?,stop_reason=? WHERE account_id=?")
                .param(pending ? "STOPPING" : "STOPPED")
                .param(pending ? null : "ADMIN")
                .param(driver.id())
                .update();
        jdbc.sql("""
            INSERT INTO driver_stop_request(stop_id,tenant_id,driver_id,actor_id,status,reason,first_deadline)
            VALUES (?,'001',?,?,?,'관리자 요청',now())
            """)
                .params(id(), driver.id(), id(), pending ? "PENDING" : "CONFIRMED")
                .update();
    }

    @Test
    @DisplayName("F-ACC-23 E1 두 처리자가 같은 종료와 늦은 준비를 받아도 사유·세션 종료·감사는 한 번만 확정한다")
    void end() throws Exception {
        var master = staff("TENANT_MASTER", "001", "이전담당");
        contacts.replace(master.id(), master.role(), "001", "중간담당", null, Instant.now());
        contacts.replace(master.id(), master.role(), "001", "최종담당", null, Instant.now());
        staff("TENANT_GENERAL", "001", "직원");
        var driver = staff("DRIVER", "001", "기사");
        request(driver, true);
        var stopped = staff("DRIVER", "001", "승인기사");
        request(stopped, false);
        staff("DRIVER", "002", "타지역");
        var central = staff("CENTRAL_MASTER", null, "중앙관리");
        var end = event(change("ENDED", 5, 5));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> handler.handle(end));
            var b = pool.submit(() -> handler.handle(event(change("ENDED", 5, 5))));
            a.get(20, TimeUnit.SECONDS);
            b.get(20, TimeUnit.SECONDS);
        }
        handler.handle(end);
        handler.handle(event(change("READY", 2, 2)));
        assertThat(
                        value(
                                "SELECT count(*) FROM account WHERE status='STOPPED' AND stop_reason='TERMINATED' AND tenant_id='001'"))
                .isEqualTo("4");
        assertThat(value("SELECT count(*) FROM login_session")).isEqualTo("2");
        assertThat(value("SELECT count(*) FROM driver_stop_request WHERE status='CONFIRMED'"))
                .isEqualTo("2");
        assertThat(jdbc.sql("SELECT confirmed_reason FROM driver_stop_request WHERE driver_id=?")
                        .param(driver.id())
                        .query(String.class)
                        .single())
                .isEqualTo("TERMINATED");
        assertThat(jdbc.sql("SELECT confirmed_reason FROM driver_stop_request WHERE driver_id=?")
                        .param(stopped.id())
                        .query(String.class)
                        .single())
                .isEqualTo("ADMIN");
        assertThatThrownBy(() -> jdbc.sql(
                                "UPDATE driver_stop_request SET confirmed_reason='ADMIN' WHERE confirmed_reason='TERMINATED'")
                        .update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(events("EV-ACC-02")).isEqualTo(2);
        assertThat(events("EV-ACC-05")).isEqualTo(2);
        assertThat(events("EV-ACC-06")).isEqualTo(4);
        assertThat(
                        value(
                                "SELECT (ended_at IS NOT NULL AND pending_work IS NULL)::text FROM tenant_followup WHERE tenant_id='001'"))
                .isEqualTo("true");
        mvc.perform(get("/central/account/admins?tenantId=001").with(as(central)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].name").value("최종담당"));
        mvc.perform(get("/central/account/admins?name=이전").with(as(central)))
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/central/account/admins/" + master.id()).with(as(central)))
                .andExpect(jsonPath("$.data.name").value("최종담당"));
        String path = "/central/account/tenant-masters/001";
        mvc.perform(get(path).with(as(central)))
                .andExpect(jsonPath("$.data.isIssued").value(true))
                .andExpect(jsonPath("$.data.name").value("최종담당"));
        mvc.perform(get("/internal/account/drivers/" + driver.id())
                        .with(fromService(ServiceModule.FIELD_OPS, new TenantId("001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountStatus").value("STOPPED"));
        // D-ACC-88 최종 담당자를 먼저 파기해도 남아 있는 교체 이력이 다시 노출되지 않는다.
        assertThat(jdbc.sql("""
                DELETE FROM staff_contact WHERE account_id=? AND tenant_id='001'
                  AND ended_at=(SELECT ended_at FROM tenant_followup WHERE tenant_id='001')
                """).param(master.id()).update()).isOne();
        mvc.perform(get("/central/account/admins?tenantId=001").with(as(central)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/central/account/admins/" + master.id()).with(as(central)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_NOT_FOUND"));
        mvc.perform(get(path).with(as(central)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isIssued").value(false))
                .andExpect(jsonPath("$.data.name").value(org.hamcrest.Matchers.nullValue()));
        jdbc.sql("DELETE FROM staff_contact WHERE account_id=?")
                .param(master.id())
                .update();
        mvc.perform(get(path).with(as(central)))
                .andExpect(jsonPath("$.data.isIssued").value(false));
    }

    @Test
    @DisplayName("F-ACC-23 E2 계정 한 건이 실패하면 해당 변경과 감사만 롤백하고 중복 종료로 미완료 건만 재처리한다")
    void rollback() {
        staff("TENANT_MASTER", "001", "담당자");
        var driver = staff("DRIVER", "001", "기사");
        var saved = jdbc.sql("SELECT phone_cipher FROM staff_contact WHERE role_code='DRIVER'")
                .query(byte[].class)
                .single();
        jdbc.sql("UPDATE staff_contact SET phone_cipher=NULL WHERE role_code='DRIVER'")
                .update();
        var end = event(change("ENDED", 5, 5));
        handler.handle(end);
        assertThat(events("EV-ACC-06")).isOne();
        assertThat(events("EV-ACC-02")).isZero();
        assertThat(value("SELECT status FROM account WHERE role_code='DRIVER'")).isEqualTo("ACTIVE");
        jdbc.sql("UPDATE staff_contact SET phone_cipher=? WHERE account_id=?")
                .params(saved, driver.id())
                .update();
        handler.handle(end);
        assertThat(events("EV-ACC-06")).isEqualTo(2);
        assertThat(events("EV-ACC-02")).isOne();
        assertThat(events("EV-ACC-05")).isOne();
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.moduta.account.application.port.SessionReplica replica;

    @Autowired
    com.moduta.account.application.session.SyncSessions sync;

    @Autowired
    SessionStore sessions;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-23 B.1 이벤트와 일일 대조 모두 종료 확정 전 관할 세션에만 원본 확인 표시를 남긴다")
    void prepareBeforeClosure(boolean daily) {
        var local = staff("TENANT_MASTER", "001", "관리자");
        var other = staff("DRIVER", "002", "다른지역");
        var seen = new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(call -> {
                    if (!seen.getAndSet(true)) {
                        assertThat(value("SELECT (ended_at IS NULL)::text FROM tenant_followup WHERE tenant_id='001'"))
                                .isEqualTo("true");
                        assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                        .isActualTransactionActive())
                                .isFalse();
                    }
                    return call.callRealMethod();
                })
                .when(replica)
                .prepare(eq(local.id()), anyLong());
        var ended = change("ENDED", 5, 5);
        if (daily) {
            doReturn(ApiResponse.of(ended)).when(tenant).latest("001");
            reconcile.execute(true);
        } else handler.handle(event(ended));
        assertThat(seen).isTrue();
        verify(replica, never()).prepare(eq(other.id()), anyLong());
        assertThat(value("SELECT status FROM account WHERE tenant_id='001'")).isEqualTo("STOPPED");
    }

    @Test
    @DisplayName("F-ACC-23 E2 F-ACC-20 Redis 표시 실패로 운영 경보가 나도 기존 접근은 차단 사본으로 복구한다")
    void blockOnCacheRecovery() {
        var master = staff("TENANT_MASTER", "001", "담당자");
        var state = sessions.find(master.id(), false).orElseThrow();
        replica.publish(state.current(Instant.now()));
        String key = "account:session:" + master.id();
        assertThat(json.readTree(redis.opsForValue().get(key)).path("result").asString())
                .isEqualTo("VALID");
        doThrow(new org.springframework.data.redis.RedisConnectionFailureException("unavailable"))
                .when(replica)
                .prepare(eq(master.id()), anyLong());
        handler.handle(event(change("ENDED", 5, 5)));
        assertThat(json.readTree(redis.opsForValue().get(key)).path("result").asString())
                .isEqualTo("BLOCKED");
        for (int i = 0; i < 10; i++) reconcile.execute(false);
        assertThat(events("EV-COM-01")).isOne();
        sync.execute();
        assertThat(json.readTree(redis.opsForValue().get(key)).path("result").asString())
                .isEqualTo("BLOCKED");
        assertThat(value("SELECT count(*) FROM login_session")).isEqualTo("1");
    }

    @Test
    @DisplayName("F-ACC-23 B.1 Redis 표시와 사본 쓰기가 모두 실패하면 DB 원본으로 차단하고 F-ACC-20이 복구한다")
    void redisUnavailableAtClosure() {
        var master = staff("TENANT_MASTER", "001", "담당자");
        replica.publish(sessions.find(master.id(), false).orElseThrow().current(Instant.now()));
        var failure = new org.springframework.data.redis.RedisConnectionFailureException("unavailable");
        doThrow(failure).when(replica).prepare(eq(master.id()), anyLong());
        doThrow(failure).when(replica).publish(any());
        handler.handle(event(change("ENDED", 5, 5)));
        assertThat(sessions.find(master.id(), false)
                        .orElseThrow()
                        .current(Instant.now())
                        .result())
                .isEqualTo("BLOCKED");
        assertThat(value("SELECT operation FROM session_sync WHERE applied_at IS NULL"))
                .isEqualTo("RESTRICT");
        doCallRealMethod().when(replica).publish(any());
        sync.execute();
        assertThat(json.readTree(redis.opsForValue().get("account:session:" + master.id()))
                        .path("result")
                        .asString())
                .isEqualTo("BLOCKED");
    }

    @Test
    @DisplayName("F-ACC-23 E3 Redis 표시가 실패한 준비 확정은 기존 제한을 유지하고 재처리로만 푼다")
    void readyRetry() {
        var master = staff("TENANT_MASTER", "001", "담당자");
        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=false").update();
        doReturn(false).doCallRealMethod().when(replica).prepare(eq(master.id()), anyLong());
        var ready = event(change("READY", 2, 2));
        handler.handle(ready);
        assertThat(value("SELECT is_ready_confirmed::text FROM tenant_followup"))
                .isEqualTo("false");
        handler.handle(ready);
        assertThat(value("SELECT is_ready_confirmed::text FROM tenant_followup"))
                .isEqualTo("true");
        assertThat(value("SELECT session_id FROM login_session")).isEqualTo(master.sessionId());
    }

    @Test
    @DisplayName("F-ACC-23 E2·E3 종료 복구 10회 후 ROOT 경보는 하나이고 원본 장애에도 제한을 유지한다")
    void retryLimit() {
        staff("DRIVER", "001", "기사");
        jdbc.sql("UPDATE staff_contact SET phone_cipher=NULL").update();
        handler.handle(event(change("ENDED", 5, 5)));
        for (int i = 0; i < 9; i++) reconcile.execute(false);
        assertThat(events("EV-COM-01")).isZero();
        reconcile.execute(false);
        reconcile.execute(false);
        verify(tenant, times(10)).latest("001");
        contacts.replace(
                value("SELECT account_id FROM account"), "DRIVER", "001", "복구기사", "01000000001", Instant.now());
        reconcile.execute(true);
        assertThat(value("SELECT status FROM account")).isEqualTo("ACTIVE");
        assertThat(events("EV-COM-01")).isOne();
        assertThat(value("SELECT (ended_at IS NOT NULL)::text FROM tenant_followup"))
                .isEqualTo("true");
    }

    @Test
    @DisplayName("F-ACC-23 E2 경보 후 실제 종료 번호에 대한 운영 요청은 한 번만 소비하고 재실패해도 자동 처리를 열지 않는다")
    void manualRetry() throws Exception {
        var driver = staff("DRIVER", "001", "기사");
        jdbc.sql("UPDATE staff_contact SET phone_cipher=NULL").update();
        var end = event(change("ENDED", 5, 5));
        handler.handle(end);
        for (int i = 0; i < 10; i++) reconcile.execute(false);
        assertThat(events("EV-COM-01")).isOne();
        String request =
                "UPDATE tenant_followup SET pending_work=pending_work||jsonb_build_object('manualRetryNo',?::bigint) WHERE tenant_id='001'";
        jdbc.sql(request).param(5).update();
        reconcile.execute(false);
        assertThat(value("SELECT (pending_work->>'manualRetryNo' IS NULL)::text FROM tenant_followup"))
                .isEqualTo("true");
        contacts.replace(driver.id(), "DRIVER", "001", "복구기사", "01000000001", Instant.now());
        jdbc.sql(request).param(4).update();
        reconcile.execute(false);
        reconcile.execute(true);
        handler.handle(end);
        assertThat(events("EV-ACC-06")).isZero();
        jdbc.sql(request).param(5).update();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> reconcile.execute(false));
            var b = pool.submit(() -> reconcile.execute(false));
            a.get(20, TimeUnit.SECONDS);
            b.get(20, TimeUnit.SECONDS);
        }
        assertThat(value("SELECT (pending_work IS NULL)::text FROM tenant_followup"))
                .isEqualTo("true");
        assertThat(value("SELECT stop_reason FROM account")).isEqualTo("TERMINATED");
        assertThat(events("EV-COM-01")).isOne();
        assertThat(events("EV-ACC-02")).isOne();
        assertThat(events("EV-ACC-05")).isOne();
        assertThat(events("EV-ACC-06")).isOne();
    }

    @Test
    @DisplayName("F-ACC-23 E2 계정 중지 뒤 종료 마감만 남으면 수동 재처리로 통지와 감사를 반복하지 않고 닫는다")
    void finishClosingAfterLastAccount() {
        staff("DRIVER", "001", "기사");
        handler.handle(event(change("ENDED", 5, 5)));
        jdbc.sql("""
                UPDATE tenant_followup SET pending_work='{"closing":true,"alerted":true,"attempts":10,"manualRevision":1}'::jsonb
                WHERE tenant_id='001'
                """).update();
        reconcile.execute(true);
        assertThat(value("SELECT pending_work->>'closing' FROM tenant_followup"))
                .isEqualTo("true");
        jdbc.sql("""
                UPDATE tenant_followup SET pending_work=pending_work||'{"manualRetryNo":5,"manualRevision":2}'::jsonb
                WHERE tenant_id='001'
                """).update();
        reconcile.execute(false);
        assertThat(value("SELECT (pending_work IS NULL)::text FROM tenant_followup"))
                .isEqualTo("true");
        assertThat(events("EV-ACC-02")).isOne();
        assertThat(events("EV-ACC-05")).isOne();
        assertThat(events("EV-ACC-06")).isOne();
        assertThat(events("EV-COM-01")).isZero();
    }

    @Test
    @DisplayName("F-ACC-07 A1 F-ACC-23 준비 대기 중 재발급으로 최초 통지와 복구 횟수를 덮지 않는다")
    void reissuedMaster(
            @Autowired ReissueStaffPassword reissue, @Autowired LoginAdmin admin, @Autowired ChangePassword passwords) {
        var central = staff("CENTRAL_MASTER", null, "중앙");
        var master = staff("TENANT_MASTER", "001", "담당자");
        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=false").update();
        String pending = null;
        for (int i = 0; i < 2; i++) {
            changeAfterReissue(central, master, reissue, admin, passwords);
            if (i == 0) {
                reconcile.execute(false);
                pending = value("SELECT pending_work::text FROM tenant_followup");
            }
        }
        assertThat(events("EV-ACC-07")).isOne();
        assertThat(value("SELECT pending_work::text FROM tenant_followup")).isEqualTo(pending);
    }

    private void changeAfterReissue(
            StaffActor central,
            StaffActor master,
            ReissueStaffPassword reissue,
            LoginAdmin admin,
            ChangePassword passwords) {
        changeTemporaryPassword(master, reissueMaster(central, master, reissue), admin, passwords);
    }

    private ReissueStaffPassword.Result reissueMaster(
            StaffActor central, StaffActor master, ReissueStaffPassword reissue) {
        return reissue.execute(
                central,
                ReissueStaffPassword.Scope.CENTRAL,
                master.id(),
                new ReissueStaffPassword.Command(id(), "REISSUE", null, "비밀번호 분실로 재발급"));
    }

    private void changeTemporaryPassword(
            StaffActor master, ReissueStaffPassword.Result issued, LoginAdmin admin, ChangePassword passwords) {
        var login = admin.execute(LoginAdminCommand.builder()
                .loginId(issued.loginId())
                .password(issued.temporaryPassword())
                .build());
        var user = jdbc.sql("SELECT session_id,session_version FROM login_session WHERE account_id=?")
                .param(master.id())
                .query((r, n) -> new CurrentUser(
                        master.id(),
                        UserRole.TENANT_MASTER,
                        new TenantId("001"),
                        r.getString(1),
                        r.getLong(2),
                        login.getSessionType(),
                        null,
                        null))
                .single();
        passwords.execute(user, new ChangePassword.Command(issued.temporaryPassword(), "Next!2x" + UUID.randomUUID()));
    }

    @Test
    @DisplayName("F-ACC-07 A1 F-ACC-23 E3 구버전 원본이 지워지면 동일 MASTER 재변경과 등록 대기 확인 뒤 한 번만 복구한다")
    void recoverDeletedLegacyNotice(
            @Autowired ReissueStaffPassword reissue, @Autowired LoginAdmin admin, @Autowired ChangePassword passwords)
            throws Exception {
        var central = staff("CENTRAL_MASTER", null, "중앙");
        var master = staff("TENANT_MASTER", "001", "담당자");
        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=false").update();
        changeAfterReissue(central, master, reissue, admin, passwords);
        var original = value("SELECT event_id::text FROM outbox_event WHERE event_type='EV-ACC-07'");
        jdbc.sql("""
            UPDATE tenant_followup SET pending_work=jsonb_build_object(
                'masterAccountId',pending_work->>'masterAccountId','changedAt',pending_work->>'changedAt','attempts',10)
            WHERE tenant_id='001'
            """).update();
        jdbc.sql("DELETE FROM outbox_event WHERE event_type='EV-ACC-07'").update();
        doReturn(ApiResponse.of(change("REGISTERED", 1, 1))).when(tenant).latest("001");
        reconcile.execute(true);
        assertThat(events("EV-ACC-07")).isZero();

        var reissued = reissueMaster(central, master, reissue);
        reconcile.execute(true);
        assertThat(events("EV-ACC-07")).isZero();
        changeTemporaryPassword(master, reissued, admin, passwords);
        assertThat(events("EV-ACC-07")).isZero();
        var reconfirmed = value("SELECT pending_work->>'reconfirmedAt' FROM tenant_followup");
        doThrow(new org.springframework.web.client.RestClientException("unavailable"))
                .doReturn(ApiResponse.of(change("REGISTERED", 1, 1)))
                .when(tenant)
                .latest("001");
        reconcile.execute(true);
        assertThat(events("EV-ACC-07")).isZero();
        assertThat(value("SELECT is_ready_confirmed::text FROM tenant_followup"))
                .isEqualTo("false");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> reconcile.execute(true));
            var second = pool.submit(() -> reconcile.execute(true));
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        assertThat(events("EV-ACC-07")).isOne();
        var replacement = value("SELECT event_id::text FROM outbox_event WHERE event_type='EV-ACC-07'");
        assertThat(replacement).isNotEqualTo(original);
        assertThat(jdbc.sql("""
            SELECT (payload->>'changedAt')::timestamptz=?::timestamptz AND occurred_at=?::timestamptz
            FROM outbox_event WHERE event_type='EV-ACC-07'
            """)
                        .params(reconfirmed, reconfirmed)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        var payload = value("SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-07'");
        assertThat(payload).contains(master.id(), "001");
        assertThat(value("SELECT pending_work->>'attempts' FROM tenant_followup"))
                .isEqualTo("10");
        jdbc.sql("DELETE FROM outbox_event WHERE event_type='EV-ACC-07'").update();
        reconcile.execute(true);
        assertThat(value("SELECT event_id::text FROM outbox_event WHERE event_type='EV-ACC-07'"))
                .isEqualTo(replacement);
        assertThat(value("SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-07'"))
                .isEqualTo(payload);
        doReturn(ApiResponse.of(change("READY", 2, 2))).when(tenant).latest("001");
        reconcile.execute(true);
        assertThat(value("SELECT (is_ready_confirmed AND pending_work IS NULL)::text FROM tenant_followup"))
                .isEqualTo("true");
    }

    @Test
    @DisplayName("F-ACC-23 E3 다른 MASTER의 구버전 대기 건은 재발급 뒤에도 새 통지를 만들지 않는다")
    void differentLegacyMaster(
            @Autowired ReissueStaffPassword reissue, @Autowired LoginAdmin admin, @Autowired ChangePassword passwords) {
        var central = staff("CENTRAL_MASTER", null, "중앙");
        var master = staff("TENANT_MASTER", "001", "담당자");
        jdbc.sql("""
            UPDATE tenant_followup SET is_ready_confirmed=false,
                pending_work=jsonb_build_object('masterAccountId',?::text,'changedAt',now())
            """).param(id()).update();
        changeAfterReissue(central, master, reissue, admin, passwords);
        doReturn(ApiResponse.of(change("REGISTERED", 1, 1))).when(tenant).latest("001");
        reconcile.execute(true);
        assertThat(events("EV-ACC-07")).isZero();
        assertThat(value("SELECT is_ready_confirmed::text FROM tenant_followup"))
                .isEqualTo("false");
    }

    @Test
    @DisplayName("F-ACC-23 P1·E4 실제 종료 번호와 최신 명단을 대조하고 충돌·이전 판으로 검증을 되살리지 않는다")
    void guidance() {
        staff("TENANT_MASTER", "001", "담당자");
        jdbc.sql("INSERT INTO migration_agency(tenant_id,legacy_org_id) VALUES ('001','org')")
                .update();
        jdbc.sql("INSERT INTO migration_scope(tenant_id,legacy_org_id,migration_id) VALUES ('001','org','m')")
                .update();
        String empty = "SELECT accept_guidance('001','org','m',5,1,0,ARRAY[]::text[])";
        assertThat(value(empty)).isEqualTo("END_MISMATCH");
        handler.handle(event(change("ENDED", 5, 5)));
        assertThat(value(empty.replace(",5,", ",4,"))).isEqualTo("END_MISMATCH");
        assertThat(value(empty)).isEqualTo("VERIFIED");
        assertThat(value("SELECT accept_guidance('001','org','m',5,1,2,ARRAY['x','x'])"))
                .isEqualTo("CONFLICT");
        assertThat(value("SELECT accept_guidance('001','org','m',5,2,1,ARRAY['x'])"))
                .isEqualTo("PENDING");
        assertThat(value(empty)).isEqualTo("STALE");
        assertThat(value("SELECT list_status FROM migration_scope")).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("F-ACC-22 E1 사용만 집계하고 0명·미발급·잘못된 호출자를 구분한다")
    void count() throws Exception {
        staff("TENANT_MASTER", "001", "담당자");
        String url = "/internal/account/tenants/001/active-driver-count";
        mvc.perform(get(url).with(fromService(ServiceModule.TENANT)))
                .andExpect(jsonPath("$.data.activeDriverCount").value(0));
        staff("DRIVER", "001", "사용");
        request(staff("DRIVER", "001", "중지중"), true);
        request(staff("DRIVER", "001", "중지"), false);
        staff("DRIVER", "002", "타지역");
        mvc.perform(get(url).with(fromService(ServiceModule.TENANT)))
                .andExpect(jsonPath("$.data.activeDriverCount").value(1))
                .andExpect(jsonPath("$.data.countedAt").isString());
        mvc.perform(get(url.replace("001", "003")).with(fromService(ServiceModule.TENANT)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_NOT_FOUND"));
        mvc.perform(get(url).with(fromService(ServiceModule.BILLING))).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("F-ACC-28 E1·E2 기사 목록 페이지와 중지 상세는 관할 Field Ops에만 반환한다")
    void copy() throws Exception {
        var first = staff("DRIVER", "001", "사용");
        var second = staff("DRIVER", "001", "중지");
        request(second, false);
        var other = staff("DRIVER", "002", "타지역");
        var caller = fromService(ServiceModule.FIELD_OPS, new TenantId("001"));
        String url = "/internal/account/driver-versions";
        var result = mvc.perform(get(url + "?size=1").with(caller))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].driverId").value(first.id()))
                .andExpect(jsonPath("$.data[0].name").doesNotHaveJsonPath())
                .andReturn();
        String next = json.readTree(result.getResponse().getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
        mvc.perform(get(url).param("cursor", next).with(caller))
                .andExpect(jsonPath("$.data[0].driverId").value(second.id()))
                .andExpect(jsonPath("$.page.size").value(1000));
        mvc.perform(get(url + "?size=1001").with(caller)).andExpect(status().isBadRequest());
        mvc.perform(get(url).with(fromService(ServiceModule.TENANT)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_CALLER_NOT_ALLOWED"));
        String path = "/internal/account/drivers/";
        mvc.perform(get(path + second.id()).with(caller))
                .andExpect(jsonPath("$.data.accountStatus").value("STOPPED"))
                .andExpect(jsonPath("$.data.stopRequestId").isString());
        mvc.perform(get(path + other.id()).with(caller))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_DRIVER_NOT_FOUND"));
        mvc.perform(get(path + second.id()).with(fromService(ServiceModule.TENANT)))
                .andExpect(status().isForbidden());
    }

    private String sign(String tenant, List<String> ids, Instant expiry) throws Exception {
        return new BillingTokenFixture(json).sign(tenant, ids, expiry);
    }

    private ResultActions lookup(StaffActor actor, String token, List<String> ids) throws Exception {
        return lookup(actor, Map.of("userVerifyToken", token, "userIds", ids));
    }

    private ResultActions lookup(StaffActor actor, Map<String, ?> body) throws Exception {
        return mvc.perform(post("/admin/account/user-lookups")
                .with(as(actor))
                .contentType("application/json")
                .content(json.writeValueAsBytes(body)));
    }

    private void assertDeniedLookup(ResultActions request, StaffActor actor, String code, String... privateValues)
            throws Exception {
        var response = request.andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.data").doesNotHaveJsonPath())
                .andReturn()
                .getResponse();
        var error = json.readTree(response.getContentAsByteArray());
        assertThat(error.propertyNames()).containsOnly("code", "message", "requestId");
        assertThat(error.toString()).doesNotContain(privateValues).doesNotContain("김이용", "김**");

        assertThat(events("EV-ACC-06")).isOne();
        var payload = value("SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-06'");
        var audit = json.readTree(payload);
        assertThat(audit.path("action").asString()).isEqualTo("USER_LOOKUP");
        assertThat(audit.path("result").asString()).isEqualTo("REJECTED");
        assertThat(audit.path("actorId").asString()).isEqualTo(actor.id());
        assertThat(payload).doesNotContain(privateValues).doesNotContain("김이용", "김**");
    }

    @Test
    @DisplayName("F-ACC-21 E1 본문에서 이용자 확인값 필드를 생략하면 개인정보 없이 거절하고 한 번만 감사한다")
    void missingVerificationToken() throws Exception {
        var actor = staff("TENANT_GENERAL", "001", "관리자");
        var userId = activeCitizen();
        assertDeniedLookup(lookup(actor, Map.of("userIds", List.of(userId))), actor, "ACC_USER_LOOKUP_DENIED", userId);
    }

    @Test
    @DisplayName("F-ACC-21 E1 Gateway 통과 뒤 세션이 남아 있어도 중지된 관리자 계정은 거절한다")
    void stoppedRequester() throws Exception {
        var actor = staff("TENANT_GENERAL", "001", "관리자");
        assertThat(jdbc.sql("UPDATE account SET status='STOPPED',stop_reason='ADMIN' WHERE account_id=?")
                        .param(actor.id())
                        .update())
                .isOne();
        assertStaleRequesterDenied(actor);
    }

    @Test
    @DisplayName("F-ACC-21 E1 Gateway 통과 뒤 세션이 남아 있어도 관리자 소속이 바뀌면 거절한다")
    void transferredRequester() throws Exception {
        var actor = staff("TENANT_GENERAL", "001", "관리자");
        // 연락처가 계정의 소속과 번호를 함께 참조하므로 새 소속에 맞춰 다시 만든다.
        jdbc.sql("DELETE FROM staff_contact WHERE account_id=?")
                .param(actor.id())
                .update();
        assertThat(jdbc.sql("UPDATE account SET tenant_id='002' WHERE account_id=?")
                        .param(actor.id())
                        .update())
                .isOne();
        contacts.add(actor.id(), actor.role(), "002", "관리자", null);
        assertStaleRequesterDenied(actor);
    }

    private void assertStaleRequesterDenied(StaffActor actor) throws Exception {
        assertThat(jdbc.sql("""
                SELECT s.session_id FROM login_session s JOIN account a USING(account_id,session_version)
                WHERE s.account_id=? AND s.absolute_expires_at>now()
                """).param(actor.id()).query(String.class).single()).isEqualTo(actor.sessionId());
        var ids = List.of(activeCitizen());
        var token = sign("001", ids, Instant.now().plusSeconds(240));
        assertDeniedLookup(lookup(actor, token, ids), actor, "ACC_REQUESTER_INVALID", token, ids.getFirst());
    }

    @Test
    @DisplayName("F-ACC-21 E1 Gateway 통과 뒤 세션이 종료돼도 거절 감사만 한 건 남긴다")
    void invalidatedLookup() throws Exception {
        var actor = staff("TENANT_GENERAL", "001", "관리자");
        var ids = List.of(id());
        var token = sign("001", ids, Instant.now().plusSeconds(240));
        jdbc.sql("DELETE FROM login_session WHERE account_id=?")
                .param(actor.id())
                .update();
        assertDeniedLookup(lookup(actor, token, ids), actor, "ACC_REQUESTER_INVALID", token, ids.getFirst());
    }

    private String activeCitizen() {
        var userId = id();
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,login_id,status,password_hash)
            VALUES (?,'CITIZEN','demo001','ACTIVE','$argon2id$v=19$fixture')
            """).param(userId).update();
        jdbc.sql(
                        "INSERT INTO citizen_profile(account_id,role_code,phone_detached_at,name_cipher) VALUES (?,'CITIZEN',now(),?)")
                .params(userId, data.seal("citizen_profile", userId, "name_cipher", "김이용"))
                .update();
        return userId;
    }

    @Test
    @DisplayName("F-ACC-21 E1 회원별 최소 정보와 감사, 서명·만료·지역·역할·대상·한도 위반은 전체 거절")
    void users() throws Exception {
        var actor = staff("TENANT_GENERAL", "001", "관리자");
        var central = staff("CENTRAL_GENERAL", null, "중앙");
        var ids = List.of(activeCitizen(), id(), id());
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,withdrawn_at)
            VALUES (?,'CITIZEN','FIRST_LOGIN',NULL),(?,'CITIZEN','WITHDRAWN',now())
            """).params(ids.get(1), ids.get(2)).update();
        var expires = Instant.now().plusSeconds(240);
        var token = sign("001", ids, expires);
        lookup(actor, token, ids)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.users.length()").value(3))
                .andExpect(jsonPath("$.data.users[*].maskedName", org.hamcrest.Matchers.hasItem("김**")))
                .andExpect(jsonPath("$.data.users[*].phone").doesNotExist());
        for (String invalid : List.of(
                "",
                token + "x",
                sign("002", ids, expires),
                sign("001", ids, Instant.now().minusSeconds(1)),
                sign("001", ids, Instant.now().plusSeconds(600)),
                sign("001", ids.subList(0, 1), expires))) {
            lookup(actor, invalid, ids)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACC_USER_LOOKUP_DENIED"))
                    .andExpect(jsonPath("$.data").doesNotHaveJsonPath());
        }
        lookup(central, token, ids).andExpect(status().isForbidden());
        lookup(actor, token, Collections.nCopies(101, ids.getFirst()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_LOOKUP_LIMIT_EXCEEDED"));
        assertThat(events("EV-ACC-06")).isEqualTo(9);
        assertThat(jdbc.sql("""
                        SELECT payload->>'result' FROM outbox_event
                        WHERE event_type='EV-ACC-06' AND payload->>'action'='USER_LOOKUP'
                        """).query(String.class).list())
                .containsOnlyOnce("SUCCESS")
                .containsOnly("SUCCESS", "REJECTED")
                .hasSize(9);
        assertThat(value("SELECT string_agg(payload::text,',') FROM outbox_event"))
                .doesNotContain("김이용", token);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-23 E3 일일 대조는 빠른 재시도 소진 뒤 등록 대기 원본에만 최초 통지를 재전송한다")
    void dailyPending(boolean legacy) {
        checkPending(legacy, true);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-23 E3 원본 무응답에는 대기, 등록 대기만 같은 EV-ACC-07 재전송, 준비는 같은 세션으로 복구한다")
    void pending(boolean legacy) {
        checkPending(legacy, false);
    }

    private void checkPending(boolean legacy, boolean daily) {
        var master = staff("TENANT_MASTER", "001", "관리자");
        UUID original = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO outbox_event(event_id,event_type,schema_version,topic,message_key,tenant_id,payload,occurred_at,status,attempt_count,sent_at)
            VALUES (?,'EV-ACC-07',1,'central.account.tenant-master-password-changed','001','001',jsonb_build_object('accountId',?::text,'tenantId','001','changedAt',now()),now(),'SENT',1,now())
            """).params(original, master.id()).update();
        jdbc.sql("""
            UPDATE tenant_followup SET is_ready_confirmed=false,pending_work=jsonb_build_object('eventId',?::text,'masterAccountId',?::text)
            """).params(original, master.id()).update();
        if (legacy) jdbc.sql("""
            UPDATE tenant_followup SET pending_work=(pending_work-'eventId')||jsonb_build_object(
             'changedAt',(SELECT occurred_at FROM outbox_event WHERE event_id=?))
            """).param(original).update();
        if (daily) {
            for (int i = 0; i < 10; i++) reconcile.execute(false);
            verify(tenant, times(10)).latest("001");
            reconcile.execute(false);
            verify(tenant, times(10)).latest("001");
        }
        var payload = value("SELECT payload::text FROM outbox_event");
        doThrow(new org.springframework.web.client.RestClientException("unavailable"))
                .doReturn(ApiResponse.of(change("REGISTERED", 1, 1)))
                .doReturn(ApiResponse.of(change("READY", 2, 2)))
                .when(tenant)
                .latest("001");
        reconcile.execute(daily);
        assertThat(value("SELECT status FROM outbox_event")).isEqualTo("SENT");
        assertThat(value("SELECT is_ready_confirmed::text FROM tenant_followup"))
                .isEqualTo("false");
        if (!legacy) {
            jdbc.sql("""
                UPDATE tenant_followup f SET pending_work=pending_work||jsonb_build_object(
                 'payload',o.payload,'topic',o.topic,'changedAt',o.occurred_at)
                FROM outbox_event o WHERE o.tenant_id=f.tenant_id
                """).update();
            jdbc.sql("DELETE FROM outbox_event WHERE event_id=?")
                    .param(original)
                    .update();
        }
        reconcile.execute(daily);
        assertThat(value("SELECT event_id||':'||status FROM outbox_event")).isEqualTo(original + ":PENDING");
        assertThat(value("SELECT payload::text FROM outbox_event")).isEqualTo(payload);
        if (legacy) {
            // 구버전의 원본이 한 번이라도 확인됐다면 이후 정리되어도 동일한 봉투로 재전송한다.
            jdbc.sql("DELETE FROM outbox_event WHERE event_id=?")
                    .param(original)
                    .update();
            doReturn(ApiResponse.of(change("REGISTERED", 1, 1)))
                    .doReturn(ApiResponse.of(change("READY", 2, 2)))
                    .when(tenant)
                    .latest("001");
            reconcile.execute(daily);
            assertThat(value("SELECT event_id||':'||status FROM outbox_event")).isEqualTo(original + ":PENDING");
            assertThat(value("SELECT payload::text FROM outbox_event")).isEqualTo(payload);
        }
        reconcile.execute(daily);
        assertThat(value("SELECT (is_ready_confirmed AND pending_work IS NULL)::text FROM tenant_followup"))
                .isEqualTo("true");
        assertThat(value("SELECT session_id FROM login_session")).isEqualTo(master.sessionId());
        assertThat(events("EV-ACC-07")).isOne();
    }
}
