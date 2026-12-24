package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.staff.StaffActor;
import com.moduta.account.infra.client.TenantStatusClient;
import com.moduta.common.core.response.ApiResponse;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

/** F-ACC-13 관리자 계정 변경과 F-ACC-16 배송기사 정보 수정·재개·재발급 중 상태 변경 경합. */
class StaffStatusIntegrationTest extends StaffIntegrationSupport {
    @Autowired
    TransactionTemplate tx;

    private static final String LOCAL = "/admin/account/admins/";
    private static final String CENTRAL = "/central/account/admins/";
    private static final String OPS = "/ops/account/operators/";
    private static final String DRIVER = "/admin/account/drivers/";

    private StaffActor master() {
        return staff("TENANT_MASTER", "001", "지역담당");
    }

    private StaffActor driver() {
        return staff("DRIVER", "001", "김기사");
    }

    private ResultActions postAs(StaffActor actor, String path, String body) throws Exception {
        return mvc.perform(
                post(path).with(as(actor)).contentType("application/json").content(body));
    }

    private ResultActions change(StaffActor actor, String path, String action, int version) throws Exception {
        return postAs(actor, path + "/" + action, "{\"expectedStateVersion\":" + version + "}");
    }

    private ResultActions edit(StaffActor actor, StaffActor driver, String body) throws Exception {
        return mvc.perform(patch(DRIVER + driver.id())
                .with(as(actor))
                .contentType("application/json")
                .content(body));
    }

    private ResultActions resume(StaffActor actor, StaffActor driver, String stopId) throws Exception {
        return postAs(actor, DRIVER + driver.id() + "/resumes", "{\"stopRequestId\":\"" + stopId + "\"}");
    }

    private String accountStatus(StaffActor account) {
        return jdbc.sql("SELECT status FROM account WHERE account_id=?")
                .param(account.id())
                .query(String.class)
                .single();
    }

    private void stopped(StaffActor account, String reason) {
        jdbc.sql("DELETE FROM login_session WHERE account_id=?")
                .param(account.id())
                .update();
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason=?,state_version=state_version+1 WHERE account_id=?")
                .params(reason, account.id())
                .update();
    }

    private String stopDriver(StaffActor actor, StaffActor driver, boolean pending) {
        String stopId = id();
        if (pending) {
            jdbc.sql("UPDATE account SET status='STOPPING' WHERE account_id=?")
                    .param(driver.id())
                    .update();
        } else {
            stopped(driver, "ADMIN");
        }
        jdbc.sql("""
                INSERT INTO driver_stop_request(stop_id,tenant_id,driver_id,actor_id,status,reason,first_deadline)
                VALUES (?,?,?,?,?,'배정 업무 변경',now())
                """)
                .params(stopId, driver.tenantId(), driver.id(), actor.id(), pending ? "PENDING" : "CONFIRMED")
                .update();
        return stopId;
    }

    @Test
    @DisplayName("F-ACC-13 기본·A1 지자체 GENERAL 직접 중지는 지자체 확인 없이 세션을 끝내고 재개만 확인한다")
    void stopTerminatesSessionAndResumeChecksTenant() throws Exception {
        var actor = master();
        var account = staff("TENANT_GENERAL", "001", "김관리");
        String path = LOCAL + account.id();
        change(actor, LOCAL + account.id().toUpperCase(java.util.Locale.ROOT), "stops", 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountId").value(account.id()))
                .andExpect(jsonPath("$.data.status").value("STOPPED"))
                .andExpect(jsonPath("$.data.stopReason").value("ADMIN"))
                .andExpect(jsonPath("$.data.stateVersion").value(2));
        verifyNoInteractions(tenant);
        assertThat(jdbc.sql("SELECT session_id FROM session_sync WHERE account_id=? AND operation='END'")
                        .param(account.id())
                        .query(String.class)
                        .single())
                .isEqualTo(account.sessionId());
        tenantStatus("PAUSED", true);
        change(actor, path, "resumes", 2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.stopReason").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.stateVersion").value(3));
        verify(tenant).status("001");
        assertThat(jdbc.sql("SELECT count(*) FROM login_session WHERE account_id=?")
                        .param(account.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(events("EV-ACC-06")).isEqualTo(2);
        assertThat(events("EV-ACC-02")).isZero();
        assertThat(events("EV-ACC-08")).isZero();
    }

    @Test
    @DisplayName("F-ACC-13 기본·A1 청구 운영 담당자 상태 변경만 새 버전과 함께 구독자에게 알린다")
    void billingEventsBelongOnlyToBillingOperator() throws Exception {
        var actor = staff("CENTRAL_MASTER", null, "중앙담당");
        var operator = staff("BILLING_OPERATOR", null, "청구담당");
        var general = staff("CENTRAL_GENERAL", null, "김관리");
        for (var account : List.of(operator, general)) {
            change(actor, CENTRAL + account.id(), "stops", 1).andExpect(status().isOk());
            change(actor, CENTRAL + account.id(), "resumes", 2).andExpect(status().isOk());
        }
        assertThat(jdbc.sql("""
                SELECT payload->>'status'||':'||(payload->>'stateVersion') FROM outbox_event
                WHERE event_type='EV-ACC-08' AND payload->>'accountId'=? AND message_key=?
                AND topic='central.account.billing-operator-status-changed' AND payload->>'changedAt' IS NOT NULL
                ORDER BY (payload->>'stateVersion')::bigint
                """)
                        .params(operator.id(), operator.id())
                        .query(String.class)
                        .list())
                .containsExactly("STOPPED:2", "ACTIVE:3");
        assertThat(events("EV-ACC-08")).isEqualTo(2);
        assertThat(events("EV-ACC-06")).isEqualTo(4);
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-13 E1 관리자 구역 밖 대상은 숨기고 MASTER에게는 교체·재발급을 안내한다")
    void rejectMasterAndHideOtherAccounts() throws Exception {
        var actor = master();
        var central = staff("CENTRAL_MASTER", null, "중앙담당");
        var other = staff("TENANT_GENERAL", "002", "다른담당");
        var root = staff("ROOT", null, "최고담당");
        change(actor, LOCAL + actor.id(), "stops", 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_CHANGE_NOT_ALLOWED"));
        change(central, CENTRAL + actor.id(), "resumes", 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_CHANGE_NOT_ALLOWED"));
        change(actor, LOCAL + other.id(), "stops", 1).andExpect(status().isNotFound());
        change(central, CENTRAL + other.id(), "stops", 1).andExpect(status().isNotFound());
        change(root, OPS + central.id(), "stops", 1).andExpect(status().isNotFound());
        verifyNoInteractions(tenant);
        assertThat(events("EV-ACC-06")).isZero();
    }

    @Test
    @DisplayName("F-ACC-13 E2 지자체가 거절하거나 판정할 수 없으면 중지 상태를 유지한다")
    void rejectUnavailableTenant() throws Exception {
        var actor = master();
        var account = staff("TENANT_GENERAL", "001", "김관리");
        stopped(account, "ADMIN");
        tenantStatus("ENDED", false);
        change(actor, LOCAL + account.id(), "resumes", 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_NOT_MANAGEABLE"));
        tenantStatus("READY", false);
        change(actor, LOCAL + account.id(), "resumes", 2)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_CHECK_UNAVAILABLE"));
        assertThat(accountStatus(account)).isEqualTo("STOPPED");
        assertThat(events("EV-ACC-06")).isZero();
    }

    @Test
    @DisplayName("F-ACC-13 E3 운영 종료된 계정은 중지·재개를 거절하고 중지 사유를 유지한다")
    void preserveTermination() throws Exception {
        var actor = master();
        var account = staff("TENANT_GENERAL", "001", "김관리");
        stopped(account, "TERMINATED");
        for (String action : List.of("stops", "resumes")) {
            change(actor, LOCAL + account.id(), action, 2)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_TERMINATED"));
        }
        assertThat(jdbc.sql("SELECT stop_reason FROM account WHERE account_id=?")
                        .param(account.id())
                        .query(String.class)
                        .single())
                .isEqualTo("TERMINATED");
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-13 E4 같은 상태를 다시 요청해도 변경하지 않는다")
    void rejectDuplicateState() throws Exception {
        var actor = master();
        var account = staff("TENANT_GENERAL", "001", "김관리");
        change(actor, LOCAL + account.id(), "resumes", 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_STATE_NOT_ALLOWED"));
        stopped(account, "ADMIN");
        change(actor, LOCAL + account.id(), "stops", 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_STATE_NOT_ALLOWED"));
        assertThat(events("EV-ACC-06")).isZero();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-13 E7 재개 뒤 늦은 중지 요청은 새 세션과 버전을 보존한다")
    void staleVersionDoesNotEndSession() throws Exception {
        var actor = staff("CENTRAL_MASTER", null, "중앙담당");
        var account = staff("BILLING_OPERATOR", null, "청구담당");
        jdbc.sql("UPDATE account SET state_version=3 WHERE account_id=?")
                .param(account.id())
                .update();
        change(actor, CENTRAL + account.id(), "stops", 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_STATE_VERSION_MISMATCH"));
        assertThat(jdbc.sql("SELECT session_id FROM login_session WHERE account_id=?")
                        .param(account.id())
                        .query(String.class)
                        .single())
                .isEqualTo(account.sessionId());
        assertThat(events("EV-ACC-08")).isZero();
    }

    @Test
    @DisplayName("API-ACC-30 상태 버전은 0 이상의 정수만 받는다")
    void strictVersion() throws Exception {
        var actor = master();
        var account = staff("TENANT_GENERAL", "001", "김관리");
        for (String value : List.of("null", "true", "1.0", "\"1\"", "-1", "9999999999999999999999")) {
            postAs(actor, LOCAL + account.id() + "/stops", "{\"expectedStateVersion\":" + value + "}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        }
        assertThat(accountStatus(account)).isEqualTo("ACTIVE");
    }

    private String openCheck() {
        var actor = master();
        String stopId = stopDriver(actor, driver(), true);
        String checkId = id();
        // V1의 인계 함수는 운영 경보와 수동 확인 건을 함께 만든다.
        assertThat(jdbc.sql("""
                SELECT handoff_driver_stop(?,?::uuid,'central.account.ops-alert-requested',
                    jsonb_build_object('causeId',?::text),?)
                """)
                        .params(stopId, id(), stopId, checkId)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        return checkId;
    }

    private void assign(String checkId, StaffActor root, StaffActor account) {
        jdbc.sql("""
                UPDATE manual_check SET assignee_id=?,assigned_by=?,assigned_at=now(),assign_seq=assign_seq+1
                WHERE manual_check_id=?
                """).params(account.id(), root.id(), checkId).update();
    }

    @Test
    @DisplayName("F-ACC-13 E10 운영 담당자의 열린 건수를 반환하고 배정이 없을 때만 중지·재개한다")
    void keepOperatorWhileAssigned() throws Exception {
        var actor = staff("ROOT", null, "최고담당");
        var account = staff("ACCOUNT_OPERATOR", null, "운영담당");
        String checkId = openCheck();
        assign(checkId, actor, account);
        change(actor, OPS + account.id(), "stops", 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_OPERATOR_ASSIGNMENT_REMAINS"))
                .andExpect(jsonPath("$.details.remainingCount").value(1))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
        assertThat(accountStatus(account)).isEqualTo("ACTIVE");
        assertThat(jdbc.sql("SELECT assignee_id FROM manual_check WHERE manual_check_id=?")
                        .param(checkId)
                        .query(String.class)
                        .single())
                .isEqualTo(account.id());
        jdbc.sql("UPDATE manual_check SET assignee_id=null,assign_seq=assign_seq+1 WHERE manual_check_id=?")
                .param(checkId)
                .update();
        change(actor, OPS + account.id(), "stops", 1).andExpect(status().isOk());
        change(actor, OPS + account.id(), "resumes", 2).andExpect(status().isOk());
        assertThat(events("EV-ACC-06")).isEqualTo(2);
        assertThat(events("EV-ACC-08")).isZero();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-13 E10 운영 담당자 새 배정과 중지는 같은 계정 행을 잠가 한쪽만 확정한다")
    void serializeOperatorStopAndAssignment() throws Exception {
        var actor = staff("ROOT", null, "최고담당");
        var account = staff("ACCOUNT_OPERATOR", null, "운영담당");
        String checkId = openCheck();
        // F-ACC-31 배정이 잡은 계정 잠금을 중지 트랜잭션도 사용한다.
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var assigned = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return tx.execute(transaction -> {
                    String status = jdbc.sql("SELECT status FROM account WHERE account_id=? FOR UPDATE")
                            .param(account.id())
                            .query(String.class)
                            .single();
                    if (!status.equals("ACTIVE")) return false;
                    assign(checkId, actor, account);
                    return true;
                });
            });
            var stopped = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return change(actor, OPS + account.id(), "stops", 1)
                        .andReturn()
                        .getResponse()
                        .getStatus();
            });
            boolean assignedFirst = assigned.get(15, TimeUnit.SECONDS);
            assertThat(stopped.get(15, TimeUnit.SECONDS)).isEqualTo(assignedFirst ? 409 : 200);
            assertThat(accountStatus(account)).isEqualTo(assignedFirst ? "ACTIVE" : "STOPPED");
        }
    }

    @Test
    @DisplayName("F-ACC-16 기본 배송기사 이름·연락처 수정은 값이 변할 때만 버전과 이벤트를 만든다")
    void updateOnlyChangedFields() throws Exception {
        var actor = master();
        var driver = driver();
        for (int i = 0; i < 2; i++) {
            edit(actor, driver, "{\"phone\":\"01099998888\"}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.driverId").value(driver.id()))
                    .andExpect(jsonPath("$.data.name").value("김기사"))
                    .andExpect(jsonPath("$.data.phone").value("01099998888"))
                    .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.accountVersion").value(2));
        }
        assertThat(events("EV-ACC-05")).isOne();
        assertThat(events("EV-ACC-06")).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM staff_contact WHERE account_id=?")
                        .param(driver.id())
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("SELECT session_id FROM login_session WHERE account_id=?")
                        .param(driver.id())
                        .query(String.class)
                        .single())
                .isEqualTo(driver.sessionId());
    }

    @Test
    @DisplayName("F-ACC-16 A1 중지 중에도 정보 수정 가능하며 재개 뒤 다음 변경에도 해제한 번호를 전달한다")
    void preserveResumedStopAfterNextEdit() throws Exception {
        var actor = master();
        var driver = driver();
        var stopId = stopDriver(actor, driver, false);
        edit(actor, driver, "{\"name\":\"최기사\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("STOPPED"))
                .andExpect(jsonPath("$.data.accountVersion").value(3));
        resume(actor, driver, stopId.toUpperCase(java.util.Locale.ROOT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resumedStopRequestId").value(stopId))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.accountVersion").value(4));
        edit(actor, driver, "{\"phone\":\"01090009999\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("최기사"))
                .andExpect(jsonPath("$.data.accountVersion").value(5));
        assertThat(jdbc.sql("SELECT resume_version FROM driver_stop_request WHERE stop_id=? AND resumed_at IS NOT NULL")
                        .param(stopId)
                        .query(Long.class)
                        .single())
                .isEqualTo(4L);
        assertThat(jdbc.sql("""
                SELECT payload->>'lastResumedStopRequestId' FROM outbox_event WHERE event_type='EV-ACC-05'
                AND tenant_id='001' AND payload->>'tenantId'='001' AND message_key=?
                AND payload->>'accountStatus'='ACTIVE' AND payload->>'stopRequestId' IS NULL
                ORDER BY (payload->>'accountVersion')::bigint
                """).param(driver.id()).query(String.class).list()).containsExactly(stopId, stopId);
        assertThat(events("EV-ACC-05")).isEqualTo(3);
        assertThat(events("EV-ACC-06")).isEqualTo(3);
        verify(tenant, times(3)).status("001");
    }

    @Test
    @DisplayName("F-ACC-16 E1 지자체 조회 중 중지 처리로 바뀐 기사에게는 변경이 반영되지 않는다")
    void recheckAfterTenantResponse() throws Exception {
        var actor = master();
        var driver = driver();
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    stopDriver(actor, driver, true);
                    return ApiResponse.of(
                            new TenantStatusClient.Status("001", "ACTIVE", new TenantStatusClient.Flags(true)));
                })
                .when(tenant)
                .status("001");
        edit(actor, driver, "{\"name\":\"최기사\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_DRIVER_STOP_IN_PROGRESS"));
        resume(actor, driver, id())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_DRIVER_STOP_IN_PROGRESS"));
        assertThat(contacts.current(driver.id(), driver.tenantId()).name()).isEqualTo("김기사");
        assertThat(events("EV-ACC-05")).isZero();
        verify(tenant).status("001");
    }

    @Test
    @DisplayName("F-ACC-16 E2 계정 관리 불가·무응답·누락이면 기사 정보를 보존한다")
    void rejectUnconfirmedDriverChange() throws Exception {
        var actor = master();
        var driver = driver();
        String input = "{\"name\":\"최기사\"}";
        tenantStatus("REGISTERED", false);
        edit(actor, driver, input)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_NOT_MANAGEABLE"));
        tenantStatus("ACTIVE", null);
        edit(actor, driver, input)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_CHECK_UNAVAILABLE"));
        doThrow(new ResourceAccessException("timeout")).when(tenant).status("001");
        edit(actor, driver, input)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_CHECK_UNAVAILABLE"));
        assertThat(contacts.current(driver.id(), driver.tenantId()).name()).isEqualTo("김기사");
        assertThat(events("EV-ACC-05")).isZero();
    }

    @Test
    @DisplayName("F-ACC-16 E3 운영 종료된 기사와 다른 지자체의 기사에게는 어떤 변경도 허용하지 않는다")
    void rejectTerminatedAndForeignDriver() throws Exception {
        var actor = master();
        var driver = driver();
        stopped(driver, "TERMINATED");
        edit(actor, driver, "{\"name\":\"최기사\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_TERMINATED"));
        resume(actor, driver, id())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_TERMINATED"));
        var other = staff("DRIVER", "002", "타지역기사");
        edit(actor, other, "{\"name\":\"최기사\"}").andExpect(status().isNotFound());
        resume(actor, other, id()).andExpect(status().isNotFound());
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-16 E6 사용 중인 기사의 재개를 거절한다")
    void activeDriverCannotResume() throws Exception {
        resume(master(), driver(), id())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_STATE_NOT_ALLOWED"));
        verifyNoInteractions(tenant);
        assertThat(events("EV-ACC-05")).isZero();
    }

    @Test
    @DisplayName("F-ACC-16 E7 다른 중지 요청 번호로는 현재 중지를 풀지 않는다")
    void staleResumeCannotUnlock() throws Exception {
        var actor = master();
        var driver = driver();
        var stopId = stopDriver(actor, driver, false);
        resume(actor, driver, id())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_STOP_REQUEST_MISMATCH"));
        assertThat(jdbc.sql("SELECT resumed_at IS NULL FROM driver_stop_request WHERE stop_id=?")
                        .param(stopId)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(accountStatus(driver)).isEqualTo("STOPPED");
        assertThat(events("EV-ACC-05")).isZero();
    }

    @Test
    @DisplayName("API-ACC-37·38 기사 변경은 빈 입력·잘못된 연락처와 숫자·불리언의 문자열 변환을 거절한다")
    void validateDriverRequestTypes() throws Exception {
        var actor = master();
        var driver = driver();
        for (String body : List.of(
                "{}",
                "{\"name\":true}",
                "{\"name\":\"한\"}",
                "{\"phone\":1012345678}",
                "{\"phone\":\"010-1234-5678\"}")) {
            edit(actor, driver, body).andExpect(status().isBadRequest());
        }
        postAs(actor, DRIVER + driver.id() + "/resumes", "{}").andExpect(status().isBadRequest());
        resume(actor, driver, "x".repeat(36)).andExpect(status().isBadRequest());
        change(actor, LOCAL + "x".repeat(36), "stops", 1).andExpect(status().isBadRequest());
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-16 A1 두 인스턴스에서 동시에 한 중지를 재개해도 한 번만 확정한다")
    void concurrentResumesPublishOnce() throws Exception {
        var actor = master();
        var driver = driver();
        var stopId = stopDriver(actor, driver, false);
        var barrier = new CyclicBarrier(2);
        doAnswer(invocation -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return ApiResponse.of(
                            new TenantStatusClient.Status("001", "READY", new TenantStatusClient.Flags(true)));
                })
                .when(tenant)
                .status("001");
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> work = () ->
                    resume(actor, driver, stopId).andReturn().getResponse().getStatus();
            var first = pool.submit(work);
            var second = pool.submit(work);
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(events("EV-ACC-05")).isOne();
        assertThat(events("EV-ACC-06")).isOne();
    }
}
