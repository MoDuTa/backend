package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.staff.*;
import com.moduta.account.infra.client.TenantStatusClient;
import com.moduta.common.core.response.ApiResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.ResourceAccessException;

/** F-ACC-11 관리자 계정 발급, F-ACC-14 배송기사 계정 발급 */
class IssueStaffIntegrationTest extends StaffIntegrationSupport {
    private static final String ADMINS = "/admin/account/admins";
    private static final String DRIVERS = "/admin/account/drivers";
    private static final String CENTRAL = "/central/account/admins";
    private static final String MASTER = "/ops/account/central-masters";
    private static final String OPERATORS = "/ops/account/operators";

    private ResultActions issue(StaffActor actor, String path, String body) throws Exception {
        return mvc.perform(post(path)
                .with(as(actor))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String numbered(String id) {
        return """
            {"issueRequestId":"%s","name":"테스트"}
            """.formatted(id);
    }

    private static String driver(String id) {
        return """
            {"issueRequestId":"%s","name":"최기사","phone":"01012345678"}
            """.formatted(id);
    }

    private static String central(String id, String role) {
        return """
            {"issueRequestId":"%s","name":"김중앙","roleCode":"%s"}
            """.formatted(id, role);
    }

    private void noIssuance() {
        assertThat(jdbc.sql("SELECT count(*) FROM staff_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM account WHERE is_change_required")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(events("EV-ACC-06")).isZero();
        assertThat(events("EV-ACC-05")).isZero();
        assertThat(events("EV-ACC-08")).isZero();
    }

    @Test
    @DisplayName("F-ACC-11 관리자 계정 발급 API-ACC-27 일반 계정의 암호는 7일 유효하고 발급한 응답에만 있다")
    void localGeneral(@Autowired IssueAdmin admins, @Autowired Passwords passwords) throws Exception {
        var master = staff("TENANT_MASTER", "001", "지자체장");
        var request = numbered(id());
        issue(master, ADMINS, request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ISSUED"))
                .andExpect(jsonPath("$.data.accountId").isString())
                .andExpect(jsonPath("$.data.name").value("테스트"))
                .andExpect(jsonPath("$.data.loginId").value("tnt_001_gen_0001"))
                .andExpect(jsonPath("$.data.temporaryPassword").isNotEmpty())
                .andExpect(jsonPath("$.data.temporaryExpiresAt").value(org.hamcrest.Matchers.endsWith("+09:00")))
                .andExpect(jsonPath("$.data.roleCode").doesNotHaveJsonPath());
        var issued = admins.execute(
                master,
                IssueAdmin.Command.builder()
                        .name("이일반")
                        .roleCode("TENANT_GENERAL")
                        .issueRequestId(id())
                        .build());
        var stored =
                jdbc.sql("""
            SELECT password_hash FROM account WHERE account_id=? AND tenant_id='001' AND status='ACTIVE'
              AND is_change_required AND login_id='tnt_001_gen_0002'
            """).param(issued.getAccountId()).query(String.class).single();
        assertThat(passwords.matches(issued.getTemporaryPassword(), stored)).isTrue();
        var at = jdbc.sql(
                        "SELECT occurred_at FROM outbox_event WHERE event_type='EV-ACC-06' AND payload->>'targetAccountId'=?")
                .param(issued.getAccountId())
                .query((r, n) -> r.getTimestamp(1).toInstant())
                .single();
        assertThat(Duration.between(at, issued.getTemporaryExpiresAt())).isEqualTo(Duration.ofDays(7));
        assertThat(events("EV-ACC-06")).isEqualTo(2);
        verify(tenant, times(2)).status("001");
    }

    @Test
    @DisplayName("F-ACC-11 관리자 계정 발급 A1·E4 동일 요청은 기존 계정만 반환하고 입력 충돌은 지자체 조회 전 거절한다")
    void localReplay() throws Exception {
        var master = staff("TENANT_MASTER", "001", "지자체장");
        var body = numbered(id());
        issue(master, ADMINS, body).andExpect(status().isOk());
        tenantStatus("ENDED", false);
        issue(master, ADMINS, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ALREADY_ISSUED"))
                .andExpect(jsonPath("$.data.loginId").value("tnt_001_gen_0001"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist())
                .andExpect(jsonPath("$.data.temporaryExpiresAt").doesNotExist());
        issue(master, ADMINS, body.replace("테스트", "새이름"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        verify(tenant).status("001");
        assertThat(events("EV-ACC-06")).isOne();
    }

    @Test
    @DisplayName("F-ACC-11 관리자 계정 발급 D-ACC-77 키 교체 뒤에도 원래 입력만 기존 결과를 받는다")
    void replayAfterKeyRotation(@Autowired ConfigurableEnvironment environment) throws Exception {
        var master = staff("TENANT_MASTER", "001", "지자체장");
        var body = numbered(id());
        issue(master, ADMINS, body).andExpect(status().isOk());
        byte[] rotated = new byte[32];
        new java.security.SecureRandom().nextBytes(rotated);
        var source = new MapPropertySource(
                "staff-rotation-test",
                Map.of(
                        "moduta.account.protection.identity.version",
                        "4",
                        "moduta.account.protection.identity.keys.4",
                        Base64.getEncoder().encodeToString(rotated)));
        var properties = environment.getPropertySources();
        properties.addFirst(source);
        try {
            issue(master, ADMINS, body)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("ALREADY_ISSUED"))
                    .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
            issue(master, ADMINS, body.replace("테스트", "변경자"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        } finally {
            properties.remove(source.getName());
        }
        verify(tenant).status("001");
        assertThat(events("EV-ACC-06")).isOne();
    }

    @Test
    @DisplayName("F-ACC-11 관리자 계정 발급 API-ACC-43 중앙 GENERAL·청구 담당자 순번을 나누고 신규 청구 담당자만 EV-ACC-08을 보낸다")
    void centralRoles() throws Exception {
        var master = staff("CENTRAL_MASTER", null, "중앙관리자");
        String number = id(), body = central(number, "BILLING_OPERATOR");
        issue(master, CENTRAL, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loginId").value("billing_op_0001"))
                .andExpect(jsonPath("$.data.roleCode").value("BILLING_OPERATOR"));
        issue(master, CENTRAL, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ALREADY_ISSUED"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        issue(master, CENTRAL, central(number, "CENTRAL_GENERAL"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        issue(master, CENTRAL, central(id(), "CENTRAL_GENERAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loginId").value("central_gen_0001"));
        assertThat(events("EV-ACC-08")).isOne();
        assertThat(events("EV-ACC-06")).isEqualTo(2);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM outbox_event o JOIN account a ON a.account_id=o.message_key
                WHERE o.event_type='EV-ACC-08' AND a.role_code='BILLING_OPERATOR'
                  AND o.tenant_id IS NULL AND payload->>'accountId'=a.account_id
                  AND payload->>'status'='ACTIVE' AND payload->>'stateVersion'='1'
                  AND payload->>'changedAt' IS NOT NULL AND payload->>'name' IS NULL
                """).query(Integer.class).single()).isOne();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-11 관리자 계정 발급 API-ACC-43 권한 범위 밖 역할과 일반 관리자의 발급을 막는다")
    void roleOutsideScope() throws Exception {
        issue(staff("CENTRAL_MASTER", null, "중앙관리자"), CENTRAL, central(id(), "ACCOUNT_OPERATOR"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_ROLE_NOT_ISSUABLE"));
        issue(staff("TENANT_GENERAL", "001", "지역직원"), ADMINS, numbered(id())).andExpect(status().isForbidden());
        noIssuance();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-11 관리자 계정 발급 API-ACC-65 ROOT는 운영 담당자 발급 감사만 남기며 중지한 계정의 순번을 재사용하지 않는다")
    void opsOperator() throws Exception {
        var root = staff("ROOT", null, "발급관리자");
        var body = numbered(id());
        issue(root, OPERATORS, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loginId").value("account_op_0001"))
                .andExpect(jsonPath("$.data.roleCode").value("ACCOUNT_OPERATOR"));
        issue(root, OPERATORS, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ALREADY_ISSUED"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason='ADMIN' WHERE role_code='ACCOUNT_OPERATOR'")
                .update();
        issue(root, OPERATORS, numbered(id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loginId").value("account_op_0002"));
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event")
                        .query(String.class)
                        .list())
                .containsExactly("EV-ACC-06", "EV-ACC-06");
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-11 관리자 계정 발급 API-ACC-51 E1 중앙 MASTER가 동시에 신청돼도 하나만 발급된다")
    void oneCentralMaster() throws Exception {
        var root = staff("ROOT", null, "발급관리자");
        var barrier = new CyclicBarrier(2);
        Callable<Integer> task = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            var action = issue(root, MASTER, "{\"name\":\"중앙관리자\"}");
            int code = action.andReturn().getResponse().getStatus();
            if (code == 200)
                action.andExpect(jsonPath("$.data.loginId").value("central_master"))
                        .andExpect(jsonPath("$.data.temporaryPassword").isNotEmpty())
                        .andExpect(jsonPath("$.data.result").doesNotHaveJsonPath());
            else action.andExpect(jsonPath("$.code").value("ACC_CENTRAL_MASTER_EXISTS"));
            return code;
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(task);
            var second = executor.submit(task);
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(events("EV-ACC-06")).isOne();
        verifyNoInteractions(tenant);
    }

    @ParameterizedTest
    @ValueSource(strings = {ADMINS, DRIVERS})
    @DisplayName("F-ACC-11 관리자 계정 발급 E2·F-ACC-14 배송기사 계정 발급 E1 관리 불가 상태는 저장 전에 거절한다")
    void denied(String path) throws Exception {
        var master = staff("TENANT_MASTER", "001", "지역관리자");
        tenantStatus("REGISTERED", false);
        issue(master, path, path.equals(ADMINS) ? numbered(id()) : driver(id()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_NOT_MANAGEABLE"));
        verify(tenant).status("001");
        noIssuance();
    }

    @ParameterizedTest
    @ValueSource(strings = {ADMINS, DRIVERS})
    @DisplayName("F-ACC-11 관리자 계정 발급 E3·F-ACC-14 배송기사 계정 발급 E2 판정 누락·모순·무응답은 저장하지 않는다")
    void tenantUnavailable(String path) throws Exception {
        var master = staff("TENANT_MASTER", "001", "지역관리자");
        String body = path.equals(ADMINS) ? numbered(id()) : driver(id());
        tenantStatus("ACTIVE", null);
        issue(master, path, body)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_CHECK_UNAVAILABLE"));
        tenantStatus("ENDED", true);
        issue(master, path, body).andExpect(status().isServiceUnavailable());
        doThrow(new ResourceAccessException("timeout")).when(tenant).status("001");
        issue(master, path, body).andExpect(status().isServiceUnavailable());
        verify(tenant, times(3)).status("001");
        noIssuance();
    }

    @Test
    @DisplayName("F-ACC-14 배송기사 계정 발급 API-ACC-33 A1·E3 연락처 중복을 허용하고 최초 요청의 입력만 대조한다")
    void driverReplay() throws Exception {
        var master = staff("TENANT_MASTER", "001", "지자체장");
        var body = driver(id());
        tenantStatus("PAUSED", true);
        issue(master, DRIVERS, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loginId").value("drv_001_0001"))
                .andExpect(jsonPath("$.data.driverId").isString())
                .andExpect(jsonPath("$.data.accountId").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.temporaryPassword").isNotEmpty());
        issue(master, DRIVERS, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ALREADY_ISSUED"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        issue(master, DRIVERS, body.replace("01012345678", "01012345679"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REQUEST_CONFLICT"));
        issue(master, DRIVERS, driver(id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loginId").value("drv_001_0002"));
        verify(tenant, times(2)).status("001");
        assertThat(events("EV-ACC-05")).isEqualTo(2);
        assertThat(events("EV-ACC-06")).isEqualTo(2);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM outbox_event o JOIN account a ON a.account_id=o.message_key
                WHERE event_type='EV-ACC-05' AND o.tenant_id='001' AND payload->>'tenantId'='001'
                  AND payload->>'driverId'=a.account_id AND payload->>'accountStatus'='ACTIVE'
                  AND payload->>'name'='최기사' AND payload->>'phone'='01012345678'
                  AND payload->>'accountVersion'='1' AND payload->>'lastResumedStopRequestId' IS NULL
                """).query(Integer.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-06'")
                        .query(String.class)
                        .list())
                .allSatisfy(value -> assertThat(value).doesNotContain("최기사", "01012345678", "temporaryPassword"));
    }

    @Test
    @DisplayName("F-ACC-14 배송기사 계정 발급 S4 동시 요청은 한 건만 저장하고 비밀번호와 이벤트도 한 번만 준다")
    void concurrentDriver(@Autowired IssueDriver drivers) throws Exception {
        var master = staff("TENANT_MASTER", "001", "지역관리자");
        var command = IssueDriver.Command.builder()
                .issueRequestId(id())
                .name("최기사")
                .phone("01012345678")
                .build();
        var barrier = new CyclicBarrier(2);
        doAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    barrier.await(10, TimeUnit.SECONDS);
                    return ApiResponse.of(
                            new TenantStatusClient.Status("001", "READY", new TenantStatusClient.Flags(true)));
                })
                .when(tenant)
                .status("001");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> drivers.execute(master, command));
            var second = executor.submit(() -> drivers.execute(master, command));
            var rows = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(rows).extracting(r -> r.getResult()).containsExactlyInAnyOrder("ISSUED", "ALREADY_ISSUED");
            assertThat(rows.getFirst().getAccountId()).isEqualTo(rows.getLast().getAccountId());
            assertThat(rows).filteredOn(r -> r.getTemporaryPassword() != null).hasSize(1);
        }
        assertThat(events("EV-ACC-05")).isOne();
        assertThat(events("EV-ACC-06")).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM staff_request")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-14 배송기사 계정 발급 종료 반영이 확인 응답을 앞지르면 계정을 만들지 않는다")
    void concurrentEnd() throws Exception {
        var master = staff("TENANT_MASTER", "001", "지역관리자");
        doAnswer(call -> {
                    jdbc.sql("UPDATE tenant_followup SET ended_at=now() WHERE tenant_id='001'")
                            .update();
                    return ApiResponse.of(
                            new TenantStatusClient.Status("001", "READY", new TenantStatusClient.Flags(true)));
                })
                .when(tenant)
                .status("001");
        issue(master, DRIVERS, driver(id()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_NOT_MANAGEABLE"));
        noIssuance();
    }

    @Test
    @DisplayName("F-ACC-11 관리자 계정 발급·F-ACC-14 배송기사 계정 발급 요청 번호·이름·전화번호 형식 오류는 사전 거절한다")
    void strictInput() throws Exception {
        var master = staff("TENANT_MASTER", "001", "지역관리자");
        issue(master, ADMINS, numbered("invalid")).andExpect(status().isBadRequest());
        issue(master, ADMINS, numbered(id()).replace("\"테스트\"", "true")).andExpect(status().isBadRequest());
        issue(master, DRIVERS, driver(id()).replace("\"01012345678\"", "1012345678"))
                .andExpect(status().isBadRequest());
        issue(master, DRIVERS, driver(id()).replace("01012345678", "010")).andExpect(status().isBadRequest());
        noIssuance();
        verifyNoInteractions(tenant);
    }
}
