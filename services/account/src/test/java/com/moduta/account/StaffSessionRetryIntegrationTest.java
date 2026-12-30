package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.account.domain.SessionStore;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/** F-ACC-13 관리자 계정 변경, F-ACC-16 배송기사 재발급과 F-ACC-20 세션 복구의 경합. */
class StaffSessionRetryIntegrationTest extends StaffIntegrationSupport {
    @MockitoSpyBean
    SessionReplica replica;

    @MockitoSpyBean
    Passwords passwords;

    @Autowired
    SessionStore store;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    ObjectMapper json;

    @BeforeEach
    void clearPasswordInvocations() {
        // AdminCredentials 초기화 때 만든 더미 해시는 요청 처리 횟수에서 제외한다.
        clearInvocations(passwords);
    }

    private enum Operation {
        STOP,
        REPLACE,
        REISSUE,
        DRIVER
    }

    private record Request(StaffActor actor, StaffActor target, String path, String body) {}

    private Request request(Operation op) {
        if (op == Operation.STOP) {
            var admin = staff("CENTRAL_MASTER", null, "중앙관리");
            var target = staff("BILLING_OPERATOR", null, "청구담당");
            return new Request(
                    admin, target, "/central/account/admins/" + target.id() + "/stops", "{\"expectedStateVersion\":1}");
        }
        var admin = staff("TENANT_MASTER", "001", "지역관리");
        boolean driver = op == Operation.DRIVER;
        var target = staff(driver ? "DRIVER" : "TENANT_GENERAL", "001", "김담당");
        String fields = switch (op) {
            case REPLACE -> ",\"action\":\"REPLACE\",\"newName\":\"새담당자\"";
            case REISSUE -> ",\"action\":\"REISSUE\"";
            default -> "";
        };
        return new Request(
                admin,
                target,
                "/admin/account/" + (driver ? "drivers/" : "admins/") + target.id() + "/reissues",
                "{\"changeRequestId\":\"" + id() + "\",\"reason\":\"인계 절차 진행\"" + fields + "}");
    }

    private ResultActions send(Request r) throws Exception {
        return mvc.perform(post(r.path())
                .with(as(r.actor()))
                .contentType("application/json")
                .content(r.body()));
    }

    private void recover(StaffActor target, long marker) throws Exception {
        // 표시 시각만 앞당겨 실제 F-ACC-20 요청으로 같은 세션을 복구한다.
        redis.opsForValue()
                .set(
                        "account:session:" + target.id(),
                        json.writeValueAsString(Map.of(
                                "needsSourceCheck",
                                true,
                                "recordNo",
                                marker,
                                "markedAt",
                                Instant.now().minusSeconds(65))));
        var check = post("/internal/account/session-checks")
                .with(fromGateway())
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of(
                        "accountId",
                        target.id(),
                        "sessionId",
                        target.sessionId(),
                        "sessionVersion",
                        target.sessionVersion())));
        try (var executor = Executors.newSingleThreadExecutor()) {
            executor.submit(() -> mvc.perform(check))
                    .get(15, TimeUnit.SECONDS)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("VALID"))
                    .andExpect(jsonPath("$.data.recordNo").value(marker + 1));
        }
    }

    private void conflict(StaffActor target, long marker, boolean afterPrepare) {
        doAnswer(call -> {
                    if (afterPrepare)
                        assertThat((boolean) call.callRealMethod()).isTrue();
                    recover(target, marker);
                    if (afterPrepare) return true;
                    boolean prepared = (boolean) call.callRealMethod();
                    assertThat(prepared).isFalse();
                    return prepared;
                })
                .when(replica)
                .prepare(target.id(), marker);
    }

    @ParameterizedTest
    @CsvSource({"STOP,false", "REPLACE,false", "REISSUE,false", "DRIVER,false", "STOP,true", "DRIVER,true"})
    @DisplayName("F-ACC-13·16 B.1 준비 거절 또는 확정 직전 복구 뒤 순번 13으로 한 번만 확정한다")
    void retry(Operation op, boolean afterPrepare) throws Exception {
        var r = request(op);
        String id = r.target().id();
        jdbc.sql("UPDATE account SET record_no=10 WHERE account_id=?").param(id).update();
        jdbc.sql("UPDATE login_session SET record_no=10 WHERE account_id=?")
                .param(id)
                .update();
        conflict(r.target(), 11, afterPrepare);
        var result = send(r).andExpect(status().isOk());
        if (op == Operation.STOP) {
            result.andExpect(jsonPath("$.data.status").value("STOPPED"))
                    .andExpect(jsonPath("$.data.stateVersion").value(2));
            verifyNoInteractions(tenant);
        } else {
            result.andExpect(jsonPath("$.data.temporaryPassword").isString());
            if (op == Operation.REPLACE)
                result.andExpect(jsonPath("$.data.name").value("새담당자"));
            send(r).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("DONE"))
                    .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
            verify(passwords).hash(anyString());
            verify(tenant).status("001");
        }
        verify(replica).prepare(id, 13);
        var state = store.find(id, false).orElseThrow();
        assertThat(state.recordNo()).isEqualTo(13);
        assertThat(state.sessionId()).isNull();
        assertThat(state.credentialVersion()).isEqualTo(op == Operation.STOP ? 1 : 2);
        assertThat(jdbc.sql("SELECT session_id FROM session_sync WHERE account_id=? AND operation='END'")
                        .param(id)
                        .query(String.class)
                        .list())
                .containsExactly(r.target().sessionId());
        assertThat(events("EV-ACC-06")).isOne();
        assertThat(events("EV-ACC-02")).isEqualTo(op == Operation.DRIVER ? 1 : 0);
        assertThat(events("EV-ACC-08")).isEqualTo(op == Operation.STOP ? 1 : 0);
    }

    @ParameterizedTest
    @EnumSource(
            value = Operation.class,
            names = {"STOP", "DRIVER"})
    @DisplayName("F-ACC-13·16 B.1 준비 거절과 확정 직전 충돌을 합쳐 세 번이면 변경 없이 503으로 끝낸다")
    void retryLimit(Operation op) throws Exception {
        var r = request(op);
        conflict(r.target(), 2, false);
        conflict(r.target(), 4, true);
        conflict(r.target(), 6, false);
        expectSyncFailure(r);
        verify(replica, times(3)).prepare(eq(r.target().id()), anyLong());
        assertThat(store.find(r.target().id(), false).orElseThrow().recordNo()).isEqualTo(7);
    }

    @ParameterizedTest
    @EnumSource(
            value = Operation.class,
            names = {"STOP", "REPLACE"})
    @DisplayName("F-ACC-13 D-ACC-36 Redis 명령 오류는 순번 충돌로 재시도하지 않고 기존 상태를 보존한다")
    void redisFailure(Operation op) throws Exception {
        var r = request(op);
        // 실제 Redis GET이 WRONGTYPE으로 실패하도록 이 계정의 키만 목록으로 둔다.
        String key = "account:session:" + r.target().id();
        redis.opsForList().leftPush(key, "invalid");
        try {
            expectSyncFailure(r);
            verify(replica).prepare(eq(r.target().id()), anyLong());
        } finally {
            redis.delete(key);
        }
    }

    private void expectSyncFailure(Request r) throws Exception {
        send(r).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));
        var state = store.find(r.target().id(), false).orElseThrow();
        assertThat(state.status()).isEqualTo("ACTIVE");
        assertThat(state.stateVersion()).isOne();
        assertThat(state.credentialVersion()).isOne();
        assertUnchanged(r.target());
    }

    private void assertUnchanged(StaffActor target) {
        verify(passwords, never()).hash(anyString());
        assertThat(store.find(target.id(), false).orElseThrow().sessionId()).isEqualTo(target.sessionId());
        assertThat(jdbc.sql("SELECT count(*) FROM session_sync WHERE account_id=? AND operation='END'")
                        .param(target.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM staff_request WHERE target_id=?")
                        .param(target.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(events("EV-ACC-06")).isZero();
        assertThat(events("EV-ACC-02")).isZero();
        assertThat(events("EV-ACC-08")).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "STOP, ACC_STATE_VERSION_MISMATCH",
        "DRIVER, ACC_DRIVER_STOP_IN_PROGRESS",
        "REPLACE, ACC_REISSUE_IN_PROGRESS"
    })
    @DisplayName("F-ACC-13 E7·E8, F-ACC-16 E1 준비 거절 사이 상태 버전·기사 상태·자격이 바뀌면 재시도하지 않는다")
    void rejectChangedTarget(Operation op, String code) throws Exception {
        var r = request(op);
        doAnswer(call -> {
                    recover(r.target(), 2);
                    String sql = switch (op) {
                        case STOP -> "UPDATE account SET state_version=2 WHERE account_id=?";
                        case DRIVER -> "UPDATE account SET status='STOPPING' WHERE account_id=?";
                        default -> "UPDATE account SET credential_version=2 WHERE account_id=?";
                    };
                    jdbc.sql(sql).param(r.target().id()).update();
                    return call.callRealMethod();
                })
                .when(replica)
                .prepare(r.target().id(), 2);
        send(r).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(code));
        verify(replica).prepare(eq(r.target().id()), anyLong());
        assertUnchanged(r.target());
    }

    @ParameterizedTest
    @EnumSource(
            value = Operation.class,
            names = {"STOP", "DRIVER"})
    @DisplayName("F-ACC-13·16 준비 거절 뒤 요청자 세션이나 관할 권한이 사라지면 새 표시도 남기지 않는다")
    void rejectInvalidActor(Operation op) throws Exception {
        var r = request(op);
        doAnswer(call -> {
                    recover(r.target(), 2);
                    if (op == Operation.STOP)
                        jdbc.sql("DELETE FROM login_session WHERE account_id=?")
                                .param(r.actor().id())
                                .update();
                    else
                        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=false WHERE tenant_id='001'")
                                .update();
                    return call.callRealMethod();
                })
                .when(replica)
                .prepare(r.target().id(), 2);
        send(r).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACC_REQUESTER_INVALID"));
        verify(replica).prepare(eq(r.target().id()), anyLong());
        assertUnchanged(r.target());
    }

    @Test
    @DisplayName("F-ACC-16 A3 준비 거절 중 같은 번호가 확정되면 결과만 돌려주고 비밀번호와 이벤트를 반복하지 않는다")
    void concurrentReplay() throws Exception {
        var r = request(Operation.DRIVER);
        doAnswer(call -> {
                    recover(r.target(), 2);
                    try (var executor = Executors.newSingleThreadExecutor()) {
                        executor.submit(() -> send(r))
                                .get(15, TimeUnit.SECONDS)
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.temporaryPassword").isString());
                    }
                    return call.callRealMethod();
                })
                .when(replica)
                .prepare(r.target().id(), 2);
        send(r).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("DONE"))
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        verify(replica).prepare(r.target().id(), 4);
        verify(passwords).hash(anyString());
        assertThat(store.find(r.target().id(), false).orElseThrow().credentialVersion())
                .isEqualTo(2);
        assertThat(events("EV-ACC-02")).isOne();
        assertThat(events("EV-ACC-06")).isOne();
    }
}
