package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.session.CheckSession;
import com.moduta.account.application.session.RevokeSigningSessions;
import com.moduta.account.application.staff.IssueDriver;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.account.domain.AccountError;
import com.moduta.account.domain.SessionState;
import com.moduta.account.domain.SessionStore;
import com.nimbusds.jwt.SignedJWT;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class DriverLoginIntegrationTest extends StaffIntegrationSupport {
    @Autowired
    ObjectMapper json;

    @Autowired
    StringRedisTemplate redis;

    @MockitoSpyBean
    SessionReplica replica;

    @MockitoSpyBean
    CheckSession sessionCheck;

    @MockitoSpyBean
    Clock pod;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-03 E4·07 E3 같은 느린 pod와 다른 pod 모두 PostgreSQL에서 만료된 임시 비밀번호를 거절한다")
    void databaseExpiry(boolean samePod) throws Exception {
        temporaryPassword();
        var slow = Instant.now().minusSeconds(3);
        if (samePod) doReturn(slow).when(pod).instant();
        var first = data(login(LOGIN, password));
        var limited = actor(first);
        var original = passwordHash();
        jdbc.sql("UPDATE account SET temporary_expires_at=clock_timestamp() WHERE account_id=?")
                .param(driver)
                .update();
        doReturn(slow).when(pod).instant();
        login(LOGIN, password)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_TEMP_PASSWORD_EXPIRED"));
        change(limited, password, "Next!2x" + UUID.randomUUID())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_TEMP_PASSWORD_EXPIRED"));
        assertThat(passwordHash()).isEqualTo(original);
        assertThat(events("EV-ACC-02")).isZero();
        check(limited).andExpect(jsonPath("$.data.result").value("VALID"));
        refresh(first).andExpect(status().isOk());
    }

    private static final String LOGIN = "drv_001_10000";
    private final String password = "Test1!" + UUID.randomUUID();
    private String driver;

    @BeforeEach
    void activeDriver(@Autowired Passwords passwords) {
        driver = id();
        jdbc.sql("""
            INSERT INTO account(account_id,tenant_id,role_code,login_id,status,password_hash)
            VALUES (?,'001','DRIVER',?,'ACTIVE',?)
            """).params(driver, LOGIN, passwords.hash(password)).update();
    }

    private void temporaryPassword() {
        jdbc.sql(
                        "UPDATE account SET is_change_required=true,temporary_expires_at=now()+interval '1 hour' WHERE account_id=?")
                .param(driver)
                .update();
    }

    private ResultActions change(StaffActor actor, String current, String next) throws Exception {
        return mvc.perform(put("/me/account/password")
                .with(as(actor))
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("currentPassword", current, "newPassword", next))));
    }

    private ResultActions request(String path, Map<String, ?> body) throws Exception {
        return mvc.perform(
                post(path).with(fromGateway()).contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private ResultActions login(String name, String input) throws Exception {
        return request("/account/logins/driver", Map.of("loginId", name, "password", input));
    }

    private JsonNode data(ResultActions response) throws Exception {
        return json.readTree(response.andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .path("data");
    }

    private ResultActions refresh(JsonNode session) throws Exception {
        return request(
                "/account/token-refreshes",
                Map.of("refreshToken", session.path("refreshToken").asString()));
    }

    private StaffActor actor(JsonNode session) throws Exception {
        var claims = SignedJWT.parse(session.path("accessToken").asString()).getJWTClaimsSet();
        return new StaffActor(
                claims.getSubject(),
                "DRIVER",
                session.path("tenantId").asString(),
                claims.getStringClaim("sessionId"),
                claims.getLongClaim("sessionVersion"));
    }

    private ResultActions check(StaffActor who) throws Exception {
        return request(
                "/internal/account/session-checks",
                Map.of("accountId", who.id(), "sessionId", who.sessionId(), "sessionVersion", who.sessionVersion()));
    }

    private void ended(StaffActor who, String reason) {
        assertThat(jdbc.sql("""
            SELECT payload->>'reason' FROM outbox_event
            WHERE event_type='EV-ACC-02' AND message_key=? AND payload->>'sessionId'=?
              AND payload->>'roleCode'='DRIVER' AND tenant_id=?
            """)
                        .params(who.id(), who.sessionId(), who.tenantId())
                        .query(String.class)
                        .list())
                .containsExactly(reason);
    }

    @Test
    @DisplayName("F-ACC-03 로그인 API-ACC-10 기사의 소속과 세션을 확인하고 재로그인하면 이전 세션만 종료한다")
    void replace() throws Exception {
        var first = data(login(LOGIN, password)
                .andExpect(jsonPath("$.data.roleCode").value("DRIVER"))
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.isChangeRequired").value(false))
                .andExpect(jsonPath("$.data.isReadyPending").value(false))
                .andExpect(jsonPath("$.data.sessionType").value("NORMAL")));
        var previous = actor(first);
        assertThat(previous.id()).isEqualTo(driver);
        check(previous)
                .andExpect(jsonPath("$.data.result").value("VALID"))
                .andExpect(jsonPath("$.data.roleCode").value("DRIVER"))
                .andExpect(jsonPath("$.data.tenantId").value("001"));
        var next = data(login(LOGIN, password));
        check(previous).andExpect(jsonPath("$.data.blockReason").value("SESSION_VERSION_OLD"));
        refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_TOKEN_INVALID"));
        ended(previous, "NEW_LOGIN");
        var refreshed =
                data(refresh(next).andExpect(jsonPath("$.data.sessionType").value("NORMAL")));
        assertThat(refreshed.path("sessionAbsoluteExpiresAt")).isEqualTo(next.path("sessionAbsoluteExpiresAt"));
        assertThat(refreshed.path("refreshToken")).isNotEqualTo(next.path("refreshToken"));
        check(actor(next)).andExpect(jsonPath("$.data.result").value("VALID"));
    }

    @Test
    @DisplayName("F-ACC-03 로그인 A1·P1 실제 발급한 임시 비밀번호로는 F-ACC-07 최초 변경 전까지 제한을 유지한다")
    void firstChange(@Autowired IssueDriver issue) throws Exception {
        var issued = issue.execute(
                staff("TENANT_MASTER", "002", "지역관리자"),
                IssueDriver.Command.builder()
                        .issueRequestId(id())
                        .name("시험기사")
                        .phone("01012345678")
                        .build());
        var first = data(login(issued.getLoginId(), issued.getTemporaryPassword())
                .andExpect(jsonPath("$.data.tenantId").value("002"))
                .andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED"))
                .andExpect(jsonPath("$.data.isChangeRequired").value(true)));
        var limited = actor(first);
        assertThat(limited.id()).isEqualTo(issued.getAccountId());
        var refreshed =
                data(refresh(first).andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED")));
        var result = data(change(limited, issued.getTemporaryPassword(), password)
                .andExpect(jsonPath("$.data.result").value("CHANGED"))
                .andExpect(jsonPath("$.data.session.sessionType").value("NORMAL"))
                .andExpect(jsonPath("$.data.session.isChangeRequired").value(false)));
        ended(limited, "FIRST_CHANGE");
        refresh(refreshed).andExpect(status().isUnauthorized());
        check(actor(result.path("session"))).andExpect(jsonPath("$.data.result").value("VALID"));
        login(issued.getLoginId(), issued.getTemporaryPassword()).andExpect(status().isUnauthorized());
        login(issued.getLoginId(), password)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionType").value("NORMAL"));
    }

    @Test
    @DisplayName("F-ACC-03 로그인 E1 미등록·오입력·다른 역할·소속 불일치를 구분하지 않고 기사 세션을 거절한다")
    void invalidCredentials() throws Exception {
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,login_id,status,password_hash)
            SELECT ?, 'CITIZEN','citizen1','ACTIVE',password_hash FROM account WHERE account_id=?
            UNION ALL SELECT ?, 'CENTRAL_GENERAL','central_gen_0001','ACTIVE',password_hash FROM account WHERE account_id=?
            """).params(id(), driver, id(), driver).update();
        for (String name : new String[] {"drv_001_9999", "citizen1", "central_gen_0001", LOGIN}) {
            login(name, name.equals(LOGIN) ? "incorrect" : password)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("ACC_LOGIN_FAILED"));
        }
        request("/account/logins/admin", Map.of("loginId", LOGIN, "password", password))
                .andExpect(status().isUnauthorized());
        jdbc.sql("UPDATE account SET tenant_id='002' WHERE account_id=?")
                .param(driver)
                .update();
        login(LOGIN, password)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_LOGIN_FAILED"));
        assertThat(jdbc.sql("SELECT count(*) FROM login_session")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-03 로그인 E2 중지 처리 중에는 기존 제한 세션만 유지하고 최초 변경 전이면 로그아웃만 허용한다")
    void stopping(boolean temporary) throws Exception {
        if (temporary) temporaryPassword();
        var existing = data(login(LOGIN, password));
        jdbc.sql("UPDATE account SET status='STOPPING',record_no=record_no+1 WHERE account_id=?")
                .param(driver)
                .update();
        login(LOGIN, password)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_DRIVER_STOP_IN_PROGRESS"));
        check(actor(existing))
                .andExpect(jsonPath("$.data.result").value("VALID"))
                .andExpect(jsonPath("$.data.sessionType").value("PROCESSING_RESTRICTED"))
                .andExpect(jsonPath("$.data.isLogoutOnly").value(temporary));
        if (temporary) {
            change(actor(existing), password, "New1!" + password)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACC_LOGOUT_ONLY"));
            refresh(existing)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACC_LOGOUT_ONLY"));
        } else
            refresh(existing)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.sessionType").value("PROCESSING_RESTRICTED"));
        assertThat(events("EV-ACC-02")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"ADMIN,ACC_ACCOUNT_STOPPED", "TERMINATED,ACC_TENANT_TERMINATED"})
    @DisplayName("F-ACC-03 로그인 E3 기사 중지 사유는 비밀번호 확인 후에만 구분한다")
    void stopped(String reason, String code) throws Exception {
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason=? WHERE account_id=?")
                .params(reason, driver)
                .update();
        login(LOGIN, "incorrect")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_LOGIN_FAILED"));
        login(LOGIN, password)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    @DisplayName("F-ACC-03 로그인 E3 운영 종료 반영 후 기사 계정 정리 전에도 로그인을 막는다")
    void tenantEnded() throws Exception {
        jdbc.sql(
                        "INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed,ended_at) VALUES ('001',1,1,true,now())")
                .update();
        login(LOGIN, password)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_TERMINATED"));
    }

    @Test
    @DisplayName("F-ACC-03 로그인 E4 만료된 임시 비밀번호로 세션을 발급하지 않는다")
    void expired(@Autowired Clock clock) throws Exception {
        jdbc.sql("UPDATE account SET is_change_required=true,temporary_expires_at=? WHERE account_id=?")
                .params(Timestamp.from(clock.instant().minusSeconds(60)), driver)
                .update();
        login(LOGIN, password)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_TEMP_PASSWORD_EXPIRED"));
    }

    @Test
    @DisplayName("F-ACC-03 로그인 E5·S2 E2 비밀번호 검증 뒤 자격 버전이 바뀌면 이전 세션을 교체하지 않는다")
    void credentialChanged() throws Exception {
        var previous = actor(data(login(LOGIN, password)));
        doAnswer(invocation -> {
                    var prepared = invocation.callRealMethod();
                    jdbc.sql("UPDATE account SET credential_version=credential_version+1 WHERE account_id=?")
                            .param(driver)
                            .update();
                    return prepared;
                })
                .when(replica)
                .prepare(eq(driver), anyLong());
        login(LOGIN, password)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_CREDENTIAL_CHANGED"))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());
        check(previous).andExpect(jsonPath("$.data.result").value("VALID"));
        assertThat(events("EV-ACC-02")).isZero();
    }

    @Test
    @DisplayName("F-ACC-03 로그인 S2 E3 이전 세션 변경 준비에 실패하면 이전 토큰은 유효하다")
    void syncFailed() throws Exception {
        var previous = data(login(LOGIN, password));
        doThrow(new RedisConnectionFailureException("unavailable"))
                .when(replica)
                .prepare(eq(driver), anyLong());
        login(LOGIN, password)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));
        check(actor(previous)).andExpect(jsonPath("$.data.result").value("VALID"));
        refresh(previous).andExpect(status().isOk());
        assertThat(events("EV-ACC-02")).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-03 로그인 E5·S2 E1 반환 직전 동시 로그인 또는 긴급 종료가 일어나면 무효 토큰을 주지 않는다")
    void changedBeforeReturn(boolean revoke, @Autowired RevokeSigningSessions revocation) throws Exception {
        var published = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(invocation -> {
                    var result = invocation.callRealMethod();
                    SessionState.Snapshot snapshot = invocation.getArgument(0);
                    if ("VALID".equals(snapshot.result()) && snapshot.sessionVersion() == 1L) {
                        published.countDown();
                        assertThat(resume.await(15, TimeUnit.SECONDS)).isTrue();
                    }
                    return result;
                })
                .when(replica)
                .publish(any());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> login(LOGIN, password));
            JsonNode second = null;
            try {
                assertThat(published.await(15, TimeUnit.SECONDS)).isTrue();
                if (revoke)
                    revocation.execute(jdbc.sql("SELECT clock_timestamp()")
                            .query(Timestamp.class)
                            .single()
                            .toInstant());
                else second = data(login(LOGIN, password));
            } finally {
                resume.countDown();
            }
            first.get(15, TimeUnit.SECONDS)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_SESSION_NOT_ISSUED"))
                    .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                    .andExpect(jsonPath("$.data.refreshToken").doesNotExist());
            if (second != null) {
                check(actor(second)).andExpect(jsonPath("$.data.result").value("VALID"));
                refresh(second).andExpect(status().isOk());
            }
            assertThat(events("EV-ACC-02")).isOne();
        }
    }

    @Test
    @DisplayName("F-ACC-03 로그인 E5·S2 E1 세션 교체 후 원본을 확인하지 못하면 토큰을 돌려주지 않는다")
    void cannotConfirm() throws Exception {
        doThrow(AccountError.ACC_SESSION_CHECK_UNAVAILABLE.failure())
                .when(sessionCheck)
                .execute(any());
        login(LOGIN, password)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_NOT_ISSUED"))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());
    }

    @Test
    @DisplayName("F-ACC-07 비밀번호 변경 E1·E2·E3 현재 비밀번호 오류, 같은 값, 로그인 후 만료 시 제한 세션을 유지한다")
    void rejectChange(@Autowired Clock clock) throws Exception {
        temporaryPassword();
        var limited = actor(data(login(LOGIN, password)));
        String next = "New1!" + password;
        change(limited, "incorrect", next)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_PASSWORD_MISMATCH"));
        for (String invalid : new String[] {password, LOGIN}) {
            change(limited, password, invalid)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_PASSWORD_SAME"));
        }
        jdbc.sql("UPDATE account SET temporary_expires_at=? WHERE account_id=?")
                .params(Timestamp.from(clock.instant().minusSeconds(60)), driver)
                .update();
        change(limited, password, next)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_TEMP_PASSWORD_EXPIRED"));
        check(limited).andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED"));
        assertThat(events("EV-ACC-02")).isZero();
    }

    @ParameterizedTest(name = "준비 성공 후 복구={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-07 A1 F-ACC-20 복구가 준비 전이나 확정 직전에 순번만 올리면 다시 준비해 한 번만 변경한다")
    void retryFirstChange(boolean afterPrepare, @Autowired SessionStore sessions, @Autowired Passwords passwords)
            throws Exception {
        temporaryPassword();
        var limited = actor(data(login(LOGIN, password)));
        var before = sessions.find(driver, false).orElseThrow();
        long marker = before.recordNo() + 1;
        String next = "New1!" + password;
        doAnswer(invocation -> {
                    if (afterPrepare)
                        assertThat((boolean) invocation.callRealMethod()).isTrue();
                    recoverMarker(limited, marker);
                    if (afterPrepare) return true;
                    boolean prepared = (boolean) invocation.callRealMethod();
                    assertThat(prepared).isFalse();
                    return prepared;
                })
                .when(replica)
                .prepare(driver, marker);

        var result = data(change(limited, password, next)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CHANGED"))
                .andExpect(jsonPath("$.data.session.sessionType").value("NORMAL")));
        verify(replica).prepare(driver, marker + 2);
        var changed = sessions.find(driver, false).orElseThrow();
        assertThat(changed.credentialVersion()).isEqualTo(before.credentialVersion() + 1);
        assertThat(changed.changeRequired()).isFalse();
        assertThat(changed.temporaryExpiresAt()).isNull();
        assertThat(passwords.matches(next, passwordHash())).isTrue();
        assertThat(changed.sessionVersion()).isEqualTo(before.sessionVersion() + 2);
        check(limited).andExpect(jsonPath("$.data.blockReason").value("SESSION_VERSION_OLD"));
        check(actor(result.path("session"))).andExpect(jsonPath("$.data.result").value("VALID"));
        ended(limited, "FIRST_CHANGE");
        assertThat(events("EV-ACC-02")).isOne();
    }

    private void recoverMarker(StaffActor limited, long marker) throws Exception {
        // 실제 1분 대기 대신 표시 시각만 과거로 두고 다른 요청에서 원본을 복구한다.
        redis.opsForValue()
                .set(
                        "account:session:" + driver,
                        json.writeValueAsString(Map.of(
                                "needsSourceCheck",
                                true,
                                "recordNo",
                                marker,
                                "markedAt",
                                Instant.now().minusSeconds(65))));
        try (var executor = Executors.newSingleThreadExecutor()) {
            executor.submit(() -> check(limited))
                    .get(15, TimeUnit.SECONDS)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("VALID"))
                    .andExpect(jsonPath("$.data.recordNo").value(marker + 1));
        }
    }

    @Test
    @DisplayName("F-ACC-07 A1 B.1 세 번 모두 순번이 오르면 503으로 끝내고 자격과 제한 세션을 보존한다")
    void firstChangeRetryLimit() throws Exception {
        temporaryPassword();
        var limited = actor(data(login(LOGIN, password)));
        var original = passwordHash();
        clearInvocations(replica);
        doAnswer(invocation -> {
                    recoverMarker(limited, invocation.getArgument(1, Long.class));
                    return invocation.callRealMethod();
                })
                .when(replica)
                .prepare(eq(driver), anyLong());

        change(limited, password, "New1!" + password)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));
        verify(replica, times(3)).prepare(eq(driver), anyLong());
        assertThat(passwordHash()).isEqualTo(original);
        check(limited).andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED"));
        assertThat(events("EV-ACC-02")).isZero();
    }

    @ParameterizedTest(name = "임시 비밀번호 만료={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-07 E3·E5 준비 거절 뒤 임시 비밀번호가 만료되거나 자격이 바뀌면 다시 준비하지 않는다")
    void rejectInvalidFirstChange(boolean expired, @Autowired Clock clock) throws Exception {
        temporaryPassword();
        var limited = actor(data(login(LOGIN, password)));
        var original = passwordHash();
        clearInvocations(replica);
        doAnswer(invocation -> {
                    recoverMarker(limited, invocation.getArgument(1, Long.class));
                    if (expired) {
                        // DB와 JVM의 시각 차이에 관계없이 재조회 시 이미 만료되도록 한다.
                        jdbc.sql("UPDATE account SET temporary_expires_at=? WHERE account_id=?")
                                .params(Timestamp.from(clock.instant().minusSeconds(60)), driver)
                                .update();
                    } else {
                        jdbc.sql("UPDATE account SET credential_version=credential_version+1 WHERE account_id=?")
                                .param(driver)
                                .update();
                    }
                    return invocation.callRealMethod();
                })
                .when(replica)
                .prepare(eq(driver), anyLong());

        change(limited, password, "New1!" + password)
                .andExpect(expired ? status().isForbidden() : status().isConflict())
                .andExpect(jsonPath("$.code").value(expired ? "ACC_TEMP_PASSWORD_EXPIRED" : "ACC_CREDENTIAL_CHANGED"));
        verify(replica).prepare(eq(driver), anyLong());
        assertThat(passwordHash()).isEqualTo(original);
        assertThat(events("EV-ACC-02")).isZero();
    }

    @Test
    @DisplayName("F-ACC-07 비밀번호 변경 E3 중지 처리 중인 같은 세션이 Redis에 먼저 반영되면 첫 요청부터 로그아웃만 허용한다")
    void stoppingDuringChange(@Autowired SessionStore sessions) throws Exception {
        temporaryPassword();
        var limited = actor(data(login(LOGIN, password)));
        var original = passwordHash();
        doAnswer(invocation -> {
                    jdbc.sql("UPDATE account SET status='STOPPING',record_no=record_no+1 WHERE account_id=?")
                            .param(driver)
                            .update();
                    var stopping = sessions.find(driver, false).orElseThrow();
                    var snapshot = stopping.check(limited.sessionId(), limited.sessionVersion(), Instant.now());
                    assertThat(replica.publish(snapshot)).isEqualTo(SessionReplica.Write.APPLIED);
                    var prepared = (boolean) invocation.callRealMethod();
                    assertThat(prepared).isFalse();
                    return prepared;
                })
                .when(replica)
                .prepare(eq(driver), anyLong());

        change(limited, password, "New1!" + password)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_LOGOUT_ONLY"));
        assertThat(passwordHash()).isEqualTo(original);
        check(limited)
                .andExpect(jsonPath("$.data.result").value("VALID"))
                .andExpect(jsonPath("$.data.sessionType").value("PROCESSING_RESTRICTED"))
                .andExpect(jsonPath("$.data.isLogoutOnly").value(true));
        assertThat(events("EV-ACC-02")).isZero();
    }

    @Test
    @DisplayName("F-ACC-07 비밀번호 변경 D-ACC-36 최초 변경 확정 전 Redis 연결 실패 시 임시 비밀번호와 제한 세션을 유지한다")
    void syncFailedDuringChange() throws Exception {
        temporaryPassword();
        var limited = actor(data(login(LOGIN, password)));
        var original = passwordHash();
        doThrow(new RedisConnectionFailureException("unavailable"))
                .when(replica)
                .prepare(eq(driver), anyLong());

        change(limited, password, "New1!" + password)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));
        assertThat(passwordHash()).isEqualTo(original);
        check(limited)
                .andExpect(jsonPath("$.data.result").value("VALID"))
                .andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED"));
        assertThat(events("EV-ACC-02")).isZero();
    }

    private String passwordHash() {
        return jdbc.sql("SELECT password_hash FROM account WHERE account_id=?")
                .param(driver)
                .query(String.class)
                .single();
    }

    @Test
    @DisplayName("F-ACC-07 비밀번호 변경 E4 새 세션 발급에 실패해도 새 비밀번호로 로그인할 수 있다")
    void changeCommitted() throws Exception {
        temporaryPassword();
        var limited = actor(data(login(LOGIN, password)));
        String next = "New1!" + password;
        doThrow(AccountError.ACC_SESSION_CHECK_UNAVAILABLE.failure())
                .doCallRealMethod()
                .when(sessionCheck)
                .execute(any());
        change(limited, password, next)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CHANGED_LOGIN_REQUIRED"))
                .andExpect(jsonPath("$.data.session").doesNotExist());
        login(LOGIN, next)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionType").value("NORMAL"));
    }

    @Test
    @DisplayName("F-ACC-07 비밀번호 변경 E5 최초 변경 준비 직전에 재로그인이 끝나면 새 제한 세션을 보존한다")
    void replacedDuringChange() throws Exception {
        temporaryPassword();
        var old = actor(data(login(LOGIN, password)));
        var changeStarted = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        doAnswer(invocation -> {
                    if (first.getAndSet(false)) {
                        changeStarted.countDown();
                        assertThat(resume.await(15, TimeUnit.SECONDS)).isTrue();
                    }
                    return invocation.callRealMethod();
                })
                .when(replica)
                .prepare(eq(driver), anyLong());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = executor.submit(() -> change(old, password, "New1!" + password));
            StaffActor current;
            try {
                assertThat(changeStarted.await(15, TimeUnit.SECONDS)).isTrue();
                current = actor(data(login(LOGIN, password)));
            } finally {
                resume.countDown();
            }
            pending.get(15, TimeUnit.SECONDS)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_CREDENTIAL_CHANGED"));
            check(current).andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED"));
            ended(old, "NEW_LOGIN");
        }
    }

    @Test
    @DisplayName("F-ACC-04 토큰 재발급 E2 기사 리프레시 토큰 재사용은 해당 세션을 한 번만 종료한다")
    void reuse() throws Exception {
        var first = data(login(LOGIN, password));
        var latest = data(refresh(first));
        refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_TOKEN_REUSED"));
        refresh(latest)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_TOKEN_INVALID"));
        ended(actor(first), "TOKEN_REUSED");
    }
}
