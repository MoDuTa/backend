package com.moduta.account;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.staff.*;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-13 관리자 계정 변경과 F-ACC-16 배송기사 재발급. 응답 유실·동시 처리·세션 실패를 실제 DB에서 대조한다. */
class StaffReissueIntegrationTest extends StaffIntegrationSupport {
    @MockitoSpyBean
    SessionReplica replica;

    @MockitoSpyBean
    Passwords passwords;

    @Autowired
    SessionStore store;

    @Autowired
    ReissueStaffPassword change;

    @Autowired
    FindStaffRequest results;

    private StaffActor local() {
        return staff("TENANT_MASTER", "001", "지역담당");
    }

    private StaffActor driver() {
        return staff("DRIVER", "001", "김기사");
    }

    private String route(StaffActor a) {
        String path = switch (a.role()) {
            case "CENTRAL_MASTER" -> "/ops/account/central-masters";
            case "ACCOUNT_OPERATOR" -> "/ops/account/operators/" + a.id();
            case "DRIVER" -> "/admin/account/drivers/" + a.id();
            case "TENANT_GENERAL" -> "/admin/account/admins/" + a.id();
            default -> "/central/account/admins/" + a.id();
        };
        return path + "/reissues";
    }

    private ResultActions send(StaffActor admin, StaffActor account, String id, String fields) throws Exception {
        return mvc.perform(post(route(account))
                .with(as(admin))
                .contentType("application/json")
                .content("""
                       {"changeRequestId":"%s","reason":"인계 절차 진행"%s}
                       """.formatted(id, fields)));
    }

    private static final String REISSUE = ",\"action\":\"REISSUE\"";
    private static final String REPLACE = ",\"action\":\"REPLACE\",\"newName\":\"새담당자\"";

    private ResultActions lookup(StaffActor a, String prefix, String key, String action, String account)
            throws Exception {
        var req = get("/" + prefix + "/account/staff-requests/" + key)
                .param("action", action)
                .with(as(a));
        if (account != null) req.param("targetAccountId", account);
        return mvc.perform(req);
    }

    @Test
    @DisplayName("F-ACC-13 A2·A3 지자체 GENERAL 교체는 최초 요청에만 비밀번호를 주고 재조회 시 확인·세션 종료·감사를 반복하지 않는다")
    void replace() throws Exception {
        var admin = local();
        var target = staff("TENANT_GENERAL", "001", "옛담당자");
        var key = id();
        send(admin, target, key, REPLACE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("새담당자"))
                .andExpect(jsonPath("$.data.loginId").value("tnt_001_gen_0001"))
                .andExpect(jsonPath("$.data.temporaryPassword").isString())
                .andExpect(jsonPath("$.data.isPasswordWithheld").value(false))
                .andExpect(jsonPath("$.data.temporaryExpiresAt", org.hamcrest.Matchers.endsWith("+09:00")));
        var updated = store.find(target.id(), false).orElseThrow();
        assertThat(updated.credentialVersion()).isEqualTo(2);
        assertThat(updated.stateVersion()).isOne();
        assertThat(updated.sessionId()).isNull();
        assertThat(updated.changeRequired()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM staff_contact WHERE account_id=? AND ended_at IS NOT NULL")
                        .param(target.id())
                        .query(Integer.class)
                        .single())
                .isOne();
        tenantStatus("ENDED", false);
        send(admin, target, key, REPLACE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        lookup(admin, "admin", key, "REPLACE", target.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("DONE"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        verify(tenant, times(1)).status("001");
        assertThat(events("EV-ACC-06")).isOne();
        assertThat(events("EV-ACC-02")).isZero();
    }

    @Test
    @DisplayName("F-ACC-13 E6·S6 E1 같은 요청 번호로 변경 종류·대상·입력을 바꾸면 결과를 주지 않는다")
    void clash() throws Exception {
        var admin = staff("CENTRAL_MASTER", null, "중앙담당");
        var target = staff("CENTRAL_GENERAL", null, "관리담당");
        String key = id();
        send(admin, target, key, REISSUE).andExpect(status().isOk());
        send(admin, target, key, REPLACE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        lookup(admin, "central", key, "REISSUE", id()).andExpect(status().isConflict());
        lookup(admin, "central", key, "REISSUE", target.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountId").value(target.id()));
        lookup(admin, "central", id(), "REISSUE", target.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("NOT_RECEIVED"));
        assertThat(events("EV-ACC-06")).isOne();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-13 E9 청구 운영 담당자는 교체할 수 없고 비밀번호만 재발급해도 상태 통지가 나가지 않는다")
    void billing() throws Exception {
        var admin = staff("CENTRAL_MASTER", null, "중앙담당");
        var target = staff("BILLING_OPERATOR", null, "청구담당");
        send(admin, target, id(), REPLACE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_BILLING_OPERATOR_REPLACE_DENIED"));
        send(admin, target, id(), REISSUE).andExpect(status().isOk());
        assertThat(events("EV-ACC-08")).isZero();
        assertThat(store.find(target.id(), false).orElseThrow().stateVersion()).isOne();
    }

    @Test
    @DisplayName("F-ACC-13 API-ACC-52·53·70 ROOT의 중앙 MASTER 변경과 운영 담당자 변경 결과를 구별한다")
    void ops() throws Exception {
        var root = staff("ROOT", null, "운영관리");
        var master = staff("CENTRAL_MASTER", null, "기존중앙");
        var operator = staff("ACCOUNT_OPERATOR", null, "담당계정");
        String a = id(), b = id();
        send(root, master, a, REPLACE).andExpect(status().isOk());
        lookup(root, "ops", a, "REPLACE", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("새담당자"));
        send(root, operator, id(), REPLACE).andExpect(status().isBadRequest());
        send(root, operator, b, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.temporaryPassword").isString());
        lookup(root, "ops", b, "REISSUE", null).andExpect(status().isConflict());
        lookup(root, "ops", b, "REISSUE", operator.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("DONE"));
        assertThat(events("EV-ACC-06")).isEqualTo(2);
        assertThat(events("EV-ACC-02")).isZero();
    }

    @Test
    @DisplayName("F-ACC-13 E2·E3·E4 신규 교체 직전 지자체 판정을 확인하고 종료·중지 계정을 바꾸지 않는다")
    void localRejections() throws Exception {
        var admin = local();
        var target = staff("TENANT_GENERAL", "001", "기존담당");
        tenantStatus("PAUSED", false);
        send(admin, target, id(), REPLACE)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_CHECK_UNAVAILABLE"));
        tenantStatus("ENDED", false);
        send(admin, target, id(), REPLACE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_NOT_MANAGEABLE"));
        stop(target, "ADMIN");
        send(admin, target, id(), REISSUE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_STATE_NOT_ALLOWED"));
        var central = staff("CENTRAL_MASTER", null, "중앙담당");
        stop(admin, "TERMINATED");
        send(central, admin, id(), REISSUE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_TERMINATED"));
        assertThat(events("EV-ACC-06")).isZero();
    }

    @Test
    @DisplayName("F-ACC-16 A2·A3·E5 기사 재발급은 만료 전 세션만 한 번 종료하고 결과 재확인은 새 자격을 만들지 않는다")
    void driverSession() throws Exception {
        var admin = local();
        var d = driver();
        String key = id();
        send(admin, d, key, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.driverId").value(d.id()))
                .andExpect(jsonPath("$.data.name").doesNotExist())
                .andExpect(jsonPath("$.data.isPasswordWithheld").value(false))
                .andExpect(jsonPath("$.data.temporaryPassword").isString());
        send(admin, d, key, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        send(admin, driver(), key, "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        assertThat(jdbc.sql(
                                "SELECT payload->>'sessionId' FROM outbox_event WHERE event_type='EV-ACC-02' AND payload->>'reason'='REISSUE'")
                        .query(String.class)
                        .single())
                .isEqualTo(d.sessionId());
        assertThat(events("EV-ACC-05")).isZero();
        assertThat(events("EV-ACC-06")).isOne();
        verify(tenant).status("001");
    }

    private void stop(StaffActor a, String reason) {
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason=? WHERE account_id=?")
                .params(reason, a.id())
                .update();
    }

    @Test
    @DisplayName("F-ACC-16 E1·E3·E6 중지 처리 중·종료·관리자 중지 기사 재발급은 지자체 조회 없이 거절한다")
    void states() throws Exception {
        var admin = local();
        var d = driver();
        jdbc.sql("UPDATE account SET status='STOPPING' WHERE account_id=?")
                .param(d.id())
                .update();
        send(admin, d, id(), "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_DRIVER_STOP_IN_PROGRESS"));
        stop(d, "ADMIN");
        send(admin, d, id(), "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_STATE_NOT_ALLOWED"));
        stop(d, "TERMINATED");
        send(admin, d, id(), "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_TERMINATED"));
        verifyNoInteractions(tenant);
        assertThat(events("EV-ACC-02")).isZero();
    }

    @Test
    @DisplayName("F-ACC-16 E2 타 관할·준비 대기·세션 불일치는 차단하고 지자체 응답이 불완전하면 변경하지 않는다")
    void scoped() throws Exception {
        var a = local();
        var d = driver();
        send(a, staff("DRIVER", "002", "타지역"), id(), "").andExpect(status().isNotFound());
        send(new StaffActor(a.id(), a.role(), a.tenantId(), id(), 1), d, id(), "")
                .andExpect(status().isForbidden());
        tenantStatus("ACTIVE", null);
        send(a, d, id(), "").andExpect(status().isServiceUnavailable());
        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=false WHERE tenant_id='001'")
                .update();
        send(a, d, id(), "").andExpect(status().isForbidden());
        verify(tenant).status("001");
        assertThat(events("EV-ACC-06")).isZero();
    }

    @Test
    @DisplayName("D-ACC-36 원본 확인 표시를 못 남기면 자격과 세션 모두 기존 값으로 유지한다")
    void prepareFailed() throws Exception {
        var a = local();
        var d = driver();
        doReturn(false).when(replica).prepare(eq(d.id()), anyLong());
        send(a, d, id(), "")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"))
                .andExpect(jsonPath("$.message").value("잠시 후 다시 시도해 주세요."));
        assertThat(store.find(d.id(), false).orElseThrow().sessionId()).isEqualTo(d.sessionId());
        assertThat(events("EV-ACC-06")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "TENANT_GENERAL"})
    @DisplayName("F-ACC-13 E5·F-ACC-16 E4 변경 후 세션 사본 반영 실패는 비밀번호를 숨기고 변경과 복구 기록을 유지한다")
    void withheld(String role) throws Exception {
        var a = local();
        var d = staff(role, "001", "대상자");
        doThrow(new DataAccessResourceFailureException("offline")).when(replica).publish(any());
        send(a, d, id(), role.equals("DRIVER") ? "" : REISSUE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isPasswordWithheld").value(true))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        assertThat(store.find(d.id(), false).orElseThrow().credentialVersion()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM session_sync WHERE account_id=? AND operation='END'")
                        .param(d.id())
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "TENANT_GENERAL"})
    @DisplayName("F-ACC-13 E8·F-ACC-16 E8 처리 중인 대상의 다른 재발급은 거절하고 원래 요청으로 진행 여부만 확인한다")
    void concurrent(String role) throws Exception {
        var a = local();
        var d = staff(role, "001", "대상자");
        String key = id();
        var scope = role.equals("DRIVER") ? ReissueStaffPassword.Scope.DRIVER : ReissueStaffPassword.Scope.LOCAL;
        var cmd = new ReissueStaffPassword.Command(key, "REISSUE", null, "임시 비번 만료");
        CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
        doAnswer(call -> {
                    started.countDown();
                    if (!finish.await(15, TimeUnit.SECONDS)) throw new TimeoutException();
                    return call.callRealMethod();
                })
                .when(passwords)
                .hash(anyString());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> change.execute(a, scope, d.id(), cmd));
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(results.execute(a, "TENANT_MASTER", key, "REISSUE", d.id())
                                .result())
                        .isEqualTo("PROCESSING");
                lookup(a, "admin", key, "REISSUE", id())
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
                lookup(a, "admin", key, "REPLACE", d.id()).andExpect(status().isConflict());
                assertThatThrownBy(() -> change.execute(
                                a, scope, d.id(), new ReissueStaffPassword.Command(id(), "REISSUE", null, "다른 요청입니다")))
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.getErrorCode()).isEqualTo(AccountError.ACC_REISSUE_IN_PROGRESS));
            } finally {
                finish.countDown();
            }
            assertThat(first.get(15, TimeUnit.SECONDS).temporaryPassword()).isNotBlank();
        }
        assertThat(events("EV-ACC-06")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "TENANT_GENERAL"})
    @DisplayName("F-ACC-13 E5·F-ACC-16 E4 사본 반영 중 다른 재발급이 확정되면 처음 비밀번호를 숨긴다")
    void superseded(String role) throws Exception {
        var actor = local();
        var account = staff(role, "001", "직원명");
        var scope = role.equals("DRIVER") ? ReissueStaffPassword.Scope.DRIVER : ReissueStaffPassword.Scope.LOCAL;
        doAnswer(call -> {
                    var next = change.execute(
                            actor,
                            scope,
                            account.id(),
                            new ReissueStaffPassword.Command(id(), "REISSUE", null, "새 요청으로 재발급"));
                    assertThat(next.temporaryPassword()).isNotBlank();
                    return call.callRealMethod();
                })
                .when(replica)
                .publish(any());
        send(actor, account, id(), role.equals("DRIVER") ? "" : REISSUE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isPasswordWithheld").value(true))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        assertThat(store.find(account.id(), false).orElseThrow().credentialVersion())
                .isEqualTo(3);
        assertThat(events("EV-ACC-06")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-13 S6 계정 행 잠금 대기 중에도 같은 교체 요청은 처리 중이고 확정 뒤에만 완료된다")
    void waitingForAccountLock(@Autowired TransactionTemplate tx) throws Exception {
        var actor = staff("CENTRAL_MASTER", null, "중앙담당");
        var target = local();
        var key = id();
        var command = new ReissueStaffPassword.Command(key, "REPLACE", "새담당자", "인계 절차 진행");
        try (var worker = Executors.newSingleThreadExecutor()) {
            var pending = tx.execute(status -> {
                assertThat(store.find(target.id(), true)).isPresent();
                var request = worker.submit(
                        () -> change.execute(actor, ReissueStaffPassword.Scope.CENTRAL, target.id(), command));
                // 이 트랜잭션이 잡은 행 잠금을 변경 요청이 기다릴 때 조회한다.
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> jdbc.sql("""
                                SELECT EXISTS (SELECT FROM pg_locks
                                  WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                                """).query(Boolean.class).single());
                var result = results.execute(actor, "CENTRAL_MASTER", key, "REPLACE", target.id());
                assertThat(result).isEqualTo(new FindStaffRequest.Result("PROCESSING", null, null, null));
                return request;
            });
            assertThat(java.util.Objects.requireNonNull(pending)
                            .get(15, TimeUnit.SECONDS)
                            .temporaryPassword())
                    .isNotBlank();
        }
        send(actor, target, key, REPLACE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("새담당자"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        lookup(actor, "central", key, "REPLACE", target.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("DONE"))
                .andExpect(jsonPath("$.data.name").value("새담당자"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        assertThat(events("EV-ACC-06")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"휴대폰을 분실해 계정 탈취가 의심됩니다", "해킹이 의심됩니다", "도용 신고로 요청", "만료 전 비밀번호 유출"})
    @DisplayName("F-ACC-16 D-ACC-08 탈취가 의심되는 재발급은 만료·분실보다 계정 보안 사유를 우선해 기록한다")
    void securityReason(String reason) {
        var actor = local();
        var target = driver();
        change.execute(
                actor,
                ReissueStaffPassword.Scope.DRIVER,
                target.id(),
                new ReissueStaffPassword.Command(id(), "REISSUE", null, reason));
        assertThat(jdbc.sql("SELECT payload->>'reason' FROM outbox_event WHERE event_type='EV-ACC-06'")
                        .query(String.class)
                        .single())
                .isEqualTo("계정 보안");
    }

    @Test
    @DisplayName("F-ACC-16 재발급 감사에는 입력 사유의 이름·연락처가 노출되지 않고 다른 최초 입력은 거절한다")
    void protectedReason() {
        var actor = local();
        var target = driver();
        var key = id();
        var cmd = new ReissueStaffPassword.Command(key, "REISSUE", null, "김기사 01012345678 비밀번호 분실");
        change.execute(actor, ReissueStaffPassword.Scope.DRIVER, target.id(), cmd);
        assertThat(jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-06'")
                        .query(String.class)
                        .single())
                .contains("비밀번호 분실")
                .doesNotContain("김기사", "01012345678");
        assertThatThrownBy(() -> change.execute(
                        actor,
                        ReissueStaffPassword.Scope.DRIVER,
                        target.id(),
                        new ReissueStaffPassword.Command(key, "REISSUE", null, "비밀번호 분실")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AccountError.ACC_REQUEST_CONFLICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "driver", "central", "ops"})
    @DisplayName("F-ACC-11·14 S4 API-ACC-41·50·53 관할별 발급 전후 결과를 구분하고 원본 장애는 미확인으로 답한다")
    void issuanceResult(String type) throws Exception {
        String key = id();
        var a = switch (type) {
            case "central" -> staff("CENTRAL_MASTER", null, "중앙담당");
            case "ops" -> staff("ROOT", null, "운영담당");
            default -> local();
        };
        String prefix = type.equals("driver") ? "admin" : type;
        String action = type.equals("driver") ? "ISSUE_DRIVER" : "ISSUE_ADMIN";
        String endpoint = switch (type) {
            case "driver" -> "/admin/account/drivers";
            case "ops" -> "/ops/account/operators";
            default -> "/" + prefix + "/account/admins";
        };
        String fields = switch (type) {
            case "driver" -> ",\"phone\":\"01023456789\"";
            case "central" -> ",\"roleCode\":\"CENTRAL_GENERAL\"";
            default -> "";
        };
        lookup(a, prefix, key, action, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("NOT_RECEIVED"));
        mvc.perform(post(endpoint).with(as(a)).contentType("application/json").content("""
            {"name":"신규직원","issueRequestId":"%s"%s}
            """.formatted(key, fields)))
                .andExpect(status().isOk());
        lookup(a, prefix, key, action, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("DONE"))
                .andExpect(jsonPath("$.data.name").value("신규직원"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        jdbc.sql(
                        "UPDATE staff_contact SET name_cipher=set_byte(name_cipher,10,255-get_byte(name_cipher,10)) WHERE account_id<>?")
                .param(a.id())
                .update();
        lookup(a, prefix, key, action, null)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_RESULT_UNCONFIRMED"));
        assertThat(events("EV-ACC-06")).isOne();
    }

    @Test
    @DisplayName("F-ACC-13·16 대상 계정 번호가 같아도 중앙과 지자체의 관할이 다르면 연락처를 읽지 않는다")
    void contactScope() {
        var driver = driver();
        var central = staff("CENTRAL_GENERAL", null, "중앙담당");
        assertThat(contacts.current(driver.id(), "001").name()).isEqualTo("김기사");
        assertThat(contacts.current(central.id(), null).name()).isEqualTo("중앙담당");
        assertThatThrownBy(() -> contacts.current(driver.id(), "002"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AccountError.ACC_ACCOUNT_NOT_FOUND));
        assertThatThrownBy(() -> contacts.current(driver.id(), null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AccountError.ACC_ACCOUNT_NOT_FOUND));
        assertThatThrownBy(() -> contacts.current(central.id(), "001"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AccountError.ACC_ACCOUNT_NOT_FOUND));
    }

    @Test
    @DisplayName("S6 E2 원본 연락처 복호화 실패는 접수 기록 없음으로 안내하지 않는다")
    void unconfirmed() throws Exception {
        var a = local();
        var d = driver();
        String key = id();
        send(a, d, key, "").andExpect(status().isOk());
        jdbc.sql(
                        "UPDATE staff_contact SET name_cipher=set_byte(name_cipher,10,255-get_byte(name_cipher,10)) WHERE account_id=?")
                .param(d.id())
                .update();
        lookup(a, "admin", key, "REISSUE", d.id())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_RESULT_UNCONFIRMED"));
    }
}
