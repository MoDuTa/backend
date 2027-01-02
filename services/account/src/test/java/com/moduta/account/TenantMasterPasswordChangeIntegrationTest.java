package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.session.LoginAdmin;
import com.moduta.account.application.session.dto.LoginAdminCommand;
import com.moduta.account.application.staff.IssueTenantMaster;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.account.domain.SessionState;
import com.moduta.account.domain.SessionStore;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-ACC-07 비밀번호 변경. 지자체 MASTER의 최초 변경 확정 직전 F-ACC-20 세션 복구와의 경합. */
class TenantMasterPasswordChangeIntegrationTest extends StaffIntegrationSupport {
    @Autowired
    SessionStore sessions;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    ObjectMapper json;

    @MockitoSpyBean
    SessionReplica replica;

    private IssueTenantMaster.Result master;
    private SessionState before;
    private final String next = "Next!2x" + UUID.randomUUID();

    @BeforeEach
    void loginWithTemporaryPassword(@Autowired IssueTenantMaster issue, @Autowired LoginAdmin login) {
        var central = staff("CENTRAL_MASTER", null, "중앙관리");
        master = issue.execute(new IssueTenantMaster.Command("001", "담당자", central.id()));
        var limited = login.execute(LoginAdminCommand.builder()
                .loginId(master.loginId())
                .password(master.temporaryPassword())
                .build());
        assertThat(limited.getSessionType()).isEqualTo("FIRST_CHANGE_RESTRICTED");
        before = sessions.find(master.accountId(), false).orElseThrow();
        clearInvocations(replica);
    }

    @ParameterizedTest(name = "확정 직전 순번 충돌 {0}회")
    @ValueSource(ints = {1, 2})
    @DisplayName("F-ACC-07 A1 새 순번으로 다시 준비해 한 번만 변경하고 EV-ACC-07 원본을 준비 확인 작업에 남긴다")
    void retryFirstChange(int conflicts, @Autowired Passwords passwords) throws Exception {
        changeWithConflicts(conflicts)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CHANGED"))
                .andExpect(jsonPath("$.data.session.sessionType").value("READY_CHECK_PENDING"));

        verify(replica).prepare(master.accountId(), before.recordNo() + 2L * conflicts + 1);
        var changed = sessions.find(master.accountId(), false).orElseThrow();
        assertThat(changed.credentialVersion()).isEqualTo(before.credentialVersion() + 1);
        assertThat(changed.changeRequired()).isFalse();
        assertThat(changed.temporaryExpiresAt()).isNull();
        assertThat(passwords.matches(
                        next, sessions.admin(master.loginId()).orElseThrow().hash()))
                .isTrue();
        assertThat(changed.sessionVersion()).isEqualTo(before.sessionVersion() + 2);
        assertThat(endedSessions()).containsExactly(before.sessionId());
        check(before).andExpect(jsonPath("$.data.blockReason").value("SESSION_VERSION_OLD"));
        check(changed)
                .andExpect(jsonPath("$.data.result").value("VALID"))
                .andExpect(jsonPath("$.data.sessionType").value("READY_CHECK_PENDING"));
        assertThat(events("EV-ACC-02")).isZero();
        assertThat(passwordChangeAudits()).containsExactly(master.accountId());
        assertThat(events("EV-ACC-07")).isOne();
        assertThat(jdbc.sql("""
            SELECT f.pending_work->>'masterAccountId'
            FROM tenant_followup f JOIN outbox_event o USING (tenant_id)
            WHERE f.tenant_id='001' AND NOT f.is_ready_confirmed
              AND o.event_type='EV-ACC-07' AND o.message_key=f.tenant_id
              AND o.payload->>'tenantId'=f.tenant_id AND o.payload->>'accountId'=?
              AND f.pending_work->>'eventId'=o.event_id::text AND f.pending_work->>'topic'=o.topic
              AND f.pending_work->'payload'=o.payload AND (f.pending_work->>'changedAt')::timestamptz=o.occurred_at
              AND f.pending_work->>'attempts'='0'
            """).param(master.accountId()).query(String.class).single())
                .isEqualTo(master.accountId());
    }

    @Test
    @DisplayName("F-ACC-07 A1 B.1 세 번 모두 충돌하면 503으로 끝나고 임시 자격과 제한 세션을 유지한다")
    void exhaustFirstChangeAttempts() throws Exception {
        var credential = sessions.admin(master.loginId()).orElseThrow();
        changeWithConflicts(3)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));

        verify(replica, times(3)).prepare(eq(master.accountId()), anyLong());
        assertThat(sessions.admin(master.loginId()).orElseThrow()).isEqualTo(credential);
        var unchanged = sessions.find(master.accountId(), false).orElseThrow();
        assertThat(unchanged)
                .usingRecursiveComparison()
                .ignoringFields("versions.recordNo")
                .isEqualTo(before);
        assertThat(unchanged.recordNo()).isEqualTo(before.recordNo() + 6);
        check(before)
                .andExpect(jsonPath("$.data.result").value("VALID"))
                .andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED"));
        assertThat(endedSessions()).isEmpty();
        assertThat(events("EV-ACC-02")).isZero();
        assertThat(passwordChangeAudits()).isEmpty();
        assertThat(events("EV-ACC-07")).isZero();
        assertThat(jdbc.sql("SELECT pending_work IS NULL FROM tenant_followup WHERE tenant_id='001'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    private ResultActions changeWithConflicts(int conflicts) throws Exception {
        // 복구는 준비 순번보다 1 높게 확정하므로 다음 준비 순번은 2씩 오른다.
        for (int i = 0; i < conflicts; i++) {
            long marker = before.recordNo() + 2L * i + 1;
            doAnswer(call -> {
                        assertThat((boolean) call.callRealMethod()).isTrue();
                        recoverAfterPrepare(marker);
                        return true;
                    })
                    .when(replica)
                    .prepare(master.accountId(), marker);
        }
        var actor = new StaffActor(
                before.accountId(),
                before.roleCode(),
                before.tenantId(),
                Objects.requireNonNull(before.sessionId()),
                before.sessionVersion());
        var response = mvc.perform(put("/me/account/password")
                .with(as(actor))
                .contentType("application/json")
                .content(json.writeValueAsBytes(
                        Map.of("currentPassword", master.temporaryPassword(), "newPassword", next))));
        for (int i = 0; i < conflicts; i++) {
            verify(replica).prepare(master.accountId(), before.recordNo() + 2L * i + 1);
        }
        return response;
    }

    private void recoverAfterPrepare(long marker) throws Exception {
        // 실제 준비 표시에서 시각만 앞당겨 대기 없이 별도 요청으로 원본을 복구한다.
        String key = "account:session:" + master.accountId();
        var prepared = (ObjectNode) json.readTree(redis.opsForValue().get(key));
        prepared.put("markedAt", Instant.now().minusSeconds(65).toString());
        redis.opsForValue().set(key, json.writeValueAsString(prepared));
        try (var executor = Executors.newSingleThreadExecutor()) {
            executor.submit(() -> check(before))
                    .get(15, TimeUnit.SECONDS)
                    .andExpect(jsonPath("$.data.result").value("VALID"))
                    .andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED"))
                    .andExpect(jsonPath("$.data.recordNo").value(marker + 1));
        }
    }

    private ResultActions check(SessionState state) throws Exception {
        return mvc.perform(post("/internal/account/session-checks")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(Map.of(
                                "accountId",
                                state.accountId(),
                                "sessionId",
                                state.sessionId(),
                                "sessionVersion",
                                state.sessionVersion()))))
                .andExpect(status().isOk());
    }

    private List<String> endedSessions() {
        return jdbc.sql("SELECT session_id FROM session_sync WHERE account_id=? AND operation='END'")
                .param(master.accountId())
                .query(String.class)
                .list();
    }

    private List<String> passwordChangeAudits() {
        return jdbc.sql("""
            SELECT payload->>'targetAccountId' FROM outbox_event
            WHERE event_type='EV-ACC-06' AND payload->>'action'='PASSWORD_CHANGED'
            """).query(String.class).list();
    }
}
