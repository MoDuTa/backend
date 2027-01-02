package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.session.RevokeSigningSessions;
import com.moduta.account.application.staff.*;
import com.moduta.account.domain.SessionStore;
import com.moduta.common.persistence.DatabaseTime;
import com.nimbusds.jwt.SignedJWT;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** F-ACC-03·04·05·07·20 DB 기한 판정과 세션 교체 경합. */
class SessionExpiryIntegrationTest extends StaffIntegrationSupport {
    @MockitoSpyBean
    Clock clock;

    @MockitoSpyBean
    SessionReplica replica;

    @MockitoBean
    DatabaseTime time;

    @Autowired
    SessionStore store;

    @Autowired
    ObjectMapper json;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    Passwords passwords;

    private Instant now;
    private final String password = "Test1!" + UUID.randomUUID();

    @BeforeEach
    void databaseTime() {
        now = jdbc.sql("SELECT clock_timestamp()")
                .query(Timestamp.class)
                .single()
                .toInstant();
        doReturn(now).when(time).now();
    }

    private ResultActions request(String path, Map<String, ?> body) throws Exception {
        return mvc.perform(
                post(path).with(fromGateway()).contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private JsonNode data(ResultActions response) throws Exception {
        return json.readTree(response.andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .path("data");
    }

    private StaffActor limited(String role, Instant deadline) {
        var a = staff(role, "001", "시험담당");
        jdbc.sql("UPDATE account SET is_change_required=true,password_hash=?,temporary_expires_at=? WHERE account_id=?")
                .params(passwords.hash(password), Timestamp.from(deadline), a.id())
                .update();
        return a;
    }

    private ResultActions login(StaffActor a) throws Exception {
        var login = jdbc.sql("SELECT login_id FROM account WHERE account_id=?")
                .param(a.id())
                .query(String.class)
                .single();
        return request(
                "/account/logins/" + (a.role().equals("DRIVER") ? "driver" : "admin"),
                Map.of("loginId", login, "password", password));
    }

    private ResultActions change(StaffActor a) throws Exception {
        return mvc.perform(put("/me/account/password")
                .with(as(a))
                .contentType("application/json")
                .content(json.writeValueAsBytes(
                        Map.of("currentPassword", password, "newPassword", "Next!2x" + UUID.randomUUID()))));
    }

    private ResultActions refresh(JsonNode session) throws Exception {
        return request(
                "/account/token-refreshes",
                Map.of("refreshToken", session.path("refreshToken").asString()));
    }

    private ResultActions check(String id, JsonNode session) throws Exception {
        var claims = SignedJWT.parse(session.path("accessToken").asString()).getJWTClaimsSet();
        return request(
                "/internal/account/session-checks",
                Map.of(
                        "accountId",
                        id,
                        "sessionId",
                        claims.getStringClaim("sessionId"),
                        "sessionVersion",
                        claims.getLongClaim("sessionVersion")));
    }

    private Map<String, Object> snapshot(String id) {
        return jdbc.sql("""
                SELECT a.password_hash,a.credential_version,a.is_change_required,a.temporary_expires_at,
                       a.session_version,a.record_no,s.session_id,s.refresh_hash,s.login_at,s.absolute_expires_at,
                       (SELECT count(*) FROM session_sync WHERE account_id=a.account_id) AS sync_count,
                       (SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-07')) AS events
                FROM account a JOIN login_session s USING(account_id) WHERE a.account_id=?
                """).param(id).query().singleRow();
    }

    private void expired(ResultActions result) throws Exception {
        result.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACC_TEMP_PASSWORD_EXPIRED"));
    }

    @ParameterizedTest
    @CsvSource({"TENANT_GENERAL,-3", "TENANT_MASTER,3", "DRIVER,-3", "TENANT_GENERAL,3", "TENANT_MASTER,-3", "DRIVER,3"
    })
    @DisplayName("F-ACC-03 E4·07 E3 DB 만료 정각과 직후는 세션·자격·통지 그대로, 직전에는 로그인과 최초 변경 허용")
    void boundary(String role, int skew) throws Exception {
        doReturn(now.plusSeconds(skew)).when(clock).instant();
        var a = limited(role, now);
        var before = snapshot(a.id());
        for (int micros : List.of(0, 1)) {
            doReturn(now.plus(micros, ChronoUnit.MICROS)).when(time).now();
            expired(login(a));
            expired(change(a));
            assertThat(snapshot(a.id())).isEqualTo(before);
        }
        doReturn(now.minus(1, ChronoUnit.MICROS)).when(time).now();
        var session = data(login(a));
        assertThat(session.path("sessionType").asString()).isEqualTo("FIRST_CHANGE_RESTRICTED");
        var current = store.find(a.id(), false).orElseThrow();
        change(new StaffActor(a.id(), role, a.tenantId(), current.sessionId(), current.sessionVersion()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CHANGED"));
    }

    @ParameterizedTest
    @ValueSource(ints = {-30, 30})
    @DisplayName("F-ACC-11·13·14·16·18 관리자·MASTER·기사 발급과 재발급 기한은 DB 기준 7일")
    void staffExpiry(
            int skew,
            @Autowired IssueTenantMaster masters,
            @Autowired IssueAdmin admins,
            @Autowired IssueDriver drivers)
            throws Exception {
        doReturn(now.plusSeconds(skew)).when(clock).instant();
        var central = staff("CENTRAL_MASTER", null, "중앙담당");
        var local = staff("TENANT_MASTER", "001", "지역담당");
        var master = masters.execute(new IssueTenantMaster.Command("002", "시험담당", central.id()));
        var admin = admins.execute(
                central,
                IssueAdmin.Command.builder()
                        .name("시험담당")
                        .roleCode("CENTRAL_GENERAL")
                        .issueRequestId(id())
                        .build());
        var driver = drivers.execute(
                local,
                IssueDriver.Command.builder()
                        .name("시험기사")
                        .phone("01012345678")
                        .issueRequestId(id())
                        .build());
        var end = now.plus(Duration.ofDays(7));
        assertThat(List.of(master.temporaryExpiresAt(), admin.getTemporaryExpiresAt(), driver.getTemporaryExpiresAt()))
                .containsOnly(end);
        doReturn(now.plusSeconds(5)).when(time).now();
        for (var id : List.of(master.accountId(), admin.getAccountId(), driver.getAccountId())) {
            assertThat(store.find(id, false).orElseThrow().temporaryExpiresAt()).isEqualTo(end);
            boolean isDriver = id.equals(driver.getAccountId());
            var path = isDriver ? "/admin/account/drivers/" : "/central/account/admins/";
            var body = new HashMap<>(Map.of("changeRequestId", id(), "reason", "임시 비밀번호 분실"));
            if (!isDriver) body.put("action", "REISSUE");
            mvc.perform(post(path + id + "/reissues")
                            .with(as(isDriver ? local : central))
                            .contentType("application/json")
                            .content(json.writeValueAsBytes(body)))
                    .andExpect(status().isOk());
            assertThat(store.find(id, false).orElseThrow().temporaryExpiresAt()).isEqualTo(end.plusSeconds(5));
        }
    }

    private ResultActions waiting(String id, Callable<ResultActions> operation, Runnable whileBlocked)
            throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = tx.execute(s -> {
                jdbc.sql("SELECT account_id FROM account WHERE account_id=? FOR UPDATE")
                        .param(id)
                        .query(String.class)
                        .single();
                var request = pool.submit(operation);
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(Duration.ofSeconds(15))
                        .until(() -> jdbc.sql("""
                                SELECT EXISTS (SELECT FROM pg_locks WHERE NOT granted
                                  AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))
                                """).query(Boolean.class).single());
                whileBlocked.run();
                return request;
            });
            return Objects.requireNonNull(pending).get(15, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    @DisplayName("F-ACC-03 E4·07 E3 준비 거절 후 재조회와 계정 잠금 대기 뒤 정각에 만료되면 변경하지 않는다")
    void expiredDuringPrepare(boolean change, boolean lock) throws Exception {
        doReturn(now.minusSeconds(3)).when(clock).instant();
        var deadline = now.plusSeconds(1);
        var a = limited("DRIVER", deadline);
        var before = snapshot(a.id());
        Callable<ResultActions> operation = () -> change ? change(a) : login(a);
        if (lock) {
            expired(waiting(
                    a.id(), operation, () -> doReturn(deadline).when(time).now()));
        } else {
            doAnswer(call -> {
                        doReturn(deadline).when(time).now();
                        return false;
                    })
                    .when(replica)
                    .prepare(a.id(), 2);
            expired(operation.call());
            verify(replica, times(1)).prepare(a.id(), 2);
        }
        assertThat(snapshot(a.id())).isEqualTo(before);
    }

    @Test
    @DisplayName("F-ACC-03 E4 마지막 준비 거절 때 만료되면 503 대신 만료를 알린다")
    void lastPrepareExpired() throws Exception {
        var deadline = now.plusSeconds(1);
        var a = limited("DRIVER", deadline);
        var before = snapshot(a.id());
        doReturn(false, false)
                .doAnswer(call -> {
                    doReturn(deadline).when(time).now();
                    return false;
                })
                .when(replica)
                .prepare(a.id(), 2);
        expired(login(a));
        verify(replica, times(3)).prepare(a.id(), 2);
        assertThat(snapshot(a.id())).isEqualTo(before);
    }

    @ParameterizedTest
    @CsvSource({"DRIVER,false", "TENANT_GENERAL,false", "CITIZEN,true", "CITIZEN,false"})
    @DisplayName("S2·F-ACC-04·20 DB 로그인부터 24시간 또는 14일, 기존 세션은 원래 기한까지 갱신하고 정각부터 차단")
    void absoluteExpiry(String role, boolean auto) throws Exception {
        doReturn(now.minusSeconds(3)).when(clock).instant();
        String account;
        JsonNode session;
        if ("CITIZEN".equals(role)) {
            account = id();
            jdbc.sql(
                            "INSERT INTO account(account_id,role_code,status,login_id,password_hash) VALUES (?,'CITIZEN','ACTIVE','demo001',?)")
                    .params(account, passwords.hash(password))
                    .update();
            jdbc.sql("""
                    INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at)
                    VALUES (?,'CITIZEN',repeat('1',64),1,decode('01'||repeat('00',37),'hex'),now())
                    """).param(account).update();
            session = data(request(
                            "/account/logins/citizen",
                            Map.of("loginId", "demo001", "password", password, "isAutoLogin", auto)))
                    .path("session");
        } else {
            var a = limited(role, now.plusSeconds(60));
            account = a.id();
            session = data(login(a));
        }
        var end = now.plus(Duration.ofDays(auto ? 14 : 1));
        var stored = snapshot(account);
        assertThat(stored.get("login_at")).isEqualTo(Timestamp.from(now));
        assertThat(stored.get("absolute_expires_at")).isEqualTo(Timestamp.from(end));
        var claims = SignedJWT.parse(session.path("accessToken").asString()).getJWTClaimsSet();
        assertThat(claims.getIssueTime().toInstant()).isEqualTo(now.truncatedTo(ChronoUnit.SECONDS));
        assertThat(claims.getExpirationTime().toInstant())
                .isEqualTo(now.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1800));

        // SQL은 실제 PostgreSQL 시각으로 최종 갱신을 보호한다. 앱 판정만 경계로 이동한다.
        doReturn(end.minusSeconds(1)).when(time).now();
        doReturn(end.plusSeconds(3)).when(clock).instant();
        check(account, session).andExpect(jsonPath("$.data.result").value("VALID"));
        var refreshed = data(refresh(session));
        assertThat(refreshed.path("sessionAbsoluteExpiresAt")).isEqualTo(session.path("sessionAbsoluteExpiresAt"));
        var access = SignedJWT.parse(refreshed.path("accessToken").asString()).getJWTClaimsSet();
        assertThat(access.getIssueTime().toInstant())
                .isEqualTo(end.minusSeconds(1).truncatedTo(ChronoUnit.SECONDS));
        assertThat(access.getExpirationTime().toInstant()).isEqualTo(end.truncatedTo(ChronoUnit.SECONDS));
        var before = snapshot(account);
        assertThat(before.get("absolute_expires_at")).isEqualTo(stored.get("absolute_expires_at"));
        doReturn(end.minusSeconds(3)).when(clock).instant();
        for (var at : List.of(end, end.plus(1, ChronoUnit.MICROS))) {
            doReturn(at).when(time).now();
            check(account, refreshed).andExpect(jsonPath("$.data.blockReason").value("SESSION_EXPIRED"));
            refresh(refreshed)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("ACC_TOKEN_INVALID"));
            assertThat(snapshot(account)).isEqualTo(before);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"accessToken", "refreshToken", "change"})
    @DisplayName("F-ACC-05·07 빠른 pod에서 이미 발급한 세션도 같은 세션이면 종료한다")
    void legacy(String operation) throws Exception {
        var a = limited("DRIVER", now.plusSeconds(60));
        var session = data(login(a));
        var current = store.find(a.id(), false).orElseThrow();
        jdbc.sql("UPDATE login_session SET login_at=? WHERE account_id=?")
                .params(Timestamp.from(now.plusSeconds(3)), a.id())
                .update();
        doReturn(now.minusSeconds(3)).when(clock).instant();
        if (operation.equals("change")) {
            change(new StaffActor(a.id(), a.role(), a.tenantId(), current.sessionId(), current.sessionVersion()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("CHANGED"));
        } else {
            request(
                            "/account/logouts",
                            Map.of(operation, session.path(operation).asString()))
                    .andExpect(jsonPath("$.data.result").value("ENDED"));
        }
        assertThat(events("EV-ACC-02")).isEqualTo(2);
        assertThat(store.find(a.id(), false).orElseThrow().sessionId()).isNotEqualTo(current.sessionId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-05 A2·07 E5 잠금 대기 중 다른 로그인으로 바뀌면 이전 로그아웃·최초 변경이 새 세션을 끝내지 않는다")
    void replaced(boolean changing) throws Exception {
        var a = limited("DRIVER", now.plusSeconds(60));
        var session = data(login(a));
        var previous = store.find(a.id(), false).orElseThrow();
        var old = new StaffActor(a.id(), a.role(), a.tenantId(), previous.sessionId(), previous.sessionVersion());
        var sid = id();
        var response = waiting(
                a.id(),
                () -> changing
                        ? change(old)
                        : request(
                                "/account/logouts",
                                Map.of(
                                        "refreshToken",
                                        session.path("refreshToken").asString())),
                () -> {
                    store.checkRevocation(now);
                    store.replace(
                            previous, new SessionStore.Replacement(sid, "a".repeat(64), now, now.plusSeconds(300)));
                });
        if (changing)
            response.andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_CREDENTIAL_CHANGED"));
        else
            response.andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("NOT_CURRENT"));
        var current = store.find(a.id(), false).orElseThrow();
        assertThat(current.sessionId()).isEqualTo(sid);
        assertThat(current.credentialVersion()).isEqualTo(previous.credentialVersion());
        assertThat(events("EV-ACC-02")).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-04 E1 대기 중 세션이 만료되거나 JWT 초 단위로 유효한 시간이 없으면 리프레시 토큰을 소비하지 않는다")
    void refreshAtDeadline(boolean subsecond) throws Exception {
        now = now.truncatedTo(ChronoUnit.SECONDS).plusMillis(500);
        doReturn(now).when(time).now();
        var a = limited("DRIVER", now.plusSeconds(60));
        var session = data(login(a));
        var before = snapshot(a.id());
        var end = store.find(a.id(), false).orElseThrow().login().expiresAt();
        waiting(
                        a.id(),
                        () -> refresh(session),
                        () -> doReturn(subsecond ? end.minusMillis(1) : end)
                                .when(time)
                                .now())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_TOKEN_INVALID"));
        assertThat(snapshot(a.id())).isEqualTo(before);
        assertThat(jdbc.sql("SELECT count(*) FROM used_refresh WHERE account_id=?")
                        .param(a.id())
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-11·13 요청자 또는 대상 잠금 대기 중 발급자 세션이 만료되면 발급·재발급하지 않는다")
    void expiredIssuer(boolean reissue) throws Exception {
        var issuer = staff("CENTRAL_MASTER", null, "중앙관리자");
        var target = staff("CENTRAL_GENERAL", null, "중앙담당");
        var before = snapshot(target.id());
        var deadline = store.find(issuer.id(), false).orElseThrow().login().expiresAt();
        var path = "/central/account/admins" + (reissue ? "/" + target.id() + "/reissues" : "");
        var body = reissue
                ? Map.of("changeRequestId", id(), "action", "REISSUE", "reason", "임시 비밀번호 분실")
                : Map.of("issueRequestId", id(), "name", "발급시험", "roleCode", "CENTRAL_GENERAL");
        waiting(
                        reissue ? target.id() : issuer.id(),
                        () -> mvc.perform(post(path)
                                .with(as(issuer))
                                .contentType("application/json")
                                .content(json.writeValueAsBytes(body))),
                        () -> doReturn(deadline).when(time).now())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_REQUESTER_INVALID"));
        assertThat(snapshot(target.id())).isEqualTo(before);
        assertThat(jdbc.sql("SELECT count(*) FROM staff_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM account").query(Integer.class).single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-11 A1 이미 발급한 결과도 요청자 잠금 대기 중 세션이 만료되면 공개하지 않는다")
    void expiredIssuerOnReplay() throws Exception {
        var issuer = staff("CENTRAL_MASTER", null, "중앙관리자");
        var deadline = store.find(issuer.id(), false).orElseThrow().login().expiresAt();
        var body =
                json.writeValueAsBytes(Map.of("issueRequestId", id(), "name", "발급시험", "roleCode", "CENTRAL_GENERAL"));
        Callable<ResultActions> issue = () -> mvc.perform(post("/central/account/admins")
                .with(as(issuer))
                .contentType("application/json")
                .content(body));
        issue.call().andExpect(status().isOk());
        waiting(issuer.id(), issue, () -> doReturn(deadline).when(time).now())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_REQUESTER_INVALID"));
        assertThat(jdbc.sql("SELECT count(*) FROM staff_request")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-03 S2 로그인은 잠금 대기가 끝난 DB 시각부터 세션 수명을 계산한다")
    void issueAfterLock() throws Exception {
        var a = limited("DRIVER", now.plusSeconds(60));
        var acquired = now.plusSeconds(5);
        var session = data(waiting(
                a.id(), () -> login(a), () -> doReturn(acquired).when(time).now()));
        assertThat(snapshot(a.id()).get("login_at")).isEqualTo(Timestamp.from(acquired));
        assertThat(store.find(a.id(), false).orElseThrow().login().expiresAt())
                .isEqualTo(acquired.plus(Duration.ofDays(1)));
        assertThat(SignedJWT.parse(session.path("accessToken").asString())
                        .getJWTClaimsSet()
                        .getIssueTime()
                        .toInstant())
                .isEqualTo(acquired.truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    @DisplayName("F-ACC-05 A2·07 A1 최초 변경이 먼저 확정되면 기다리던 로그아웃은 새 세션을 끝내지 않는다")
    void logoutDuringChange() throws Exception {
        var a = limited("DRIVER", now.plusSeconds(60));
        var first = data(login(a));
        var previous = store.find(a.id(), false).orElseThrow();
        var old = new StaffActor(a.id(), a.role(), a.tenantId(), previous.sessionId(), previous.sessionVersion());
        var preparing = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(call -> {
                    preparing.countDown();
                    assertThat(resume.await(15, TimeUnit.SECONDS)).isTrue();
                    return call.callRealMethod();
                })
                .doCallRealMethod()
                .when(replica)
                .prepare(a.id(), previous.recordNo() + 1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var logout = pool.submit(() -> request(
                    "/account/logouts",
                    Map.of("refreshToken", first.path("refreshToken").asString())));
            JsonNode next;
            try {
                assertThat(preparing.await(15, TimeUnit.SECONDS)).isTrue();
                next = data(change(old)).path("session");
            } finally {
                resume.countDown();
            }
            logout.get(15, TimeUnit.SECONDS)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("NOT_CURRENT"));
            check(a.id(), next).andExpect(jsonPath("$.data.result").value("VALID"));
            assertThat(events("EV-ACC-02")).isEqualTo(2);
        }
    }

    @Test
    @DisplayName("F-ACC-05 A1·E1 로그아웃 대기 중 Access만 만료되면 현재 세션과 리프레시 토큰을 보존한다")
    void expiredAccessDuringLogout() throws Exception {
        var a = limited("DRIVER", now.plusSeconds(60));
        var first = data(login(a));
        var before = snapshot(a.id());
        var token = first.path("accessToken").asString();
        var end = SignedJWT.parse(token).getJWTClaimsSet().getExpirationTime().toInstant();
        waiting(
                        a.id(),
                        () -> request("/account/logouts", Map.of("accessToken", token)),
                        () -> doReturn(end).when(time).now())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("NOT_CURRENT"));
        assertThat(snapshot(a.id())).isEqualTo(before);
        refresh(first).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(ints = {-3, 3})
    @DisplayName("F-ACC-19 긴급 폐기 종료 통지는 DB 시각에 아직 유효한 세션에만 기록한다")
    void revokeLive(int skew, @Autowired RevokeSigningSessions revoke) {
        var a = staff("DRIVER", "001", "시험기사");
        doReturn(now.plusSeconds(skew)).when(clock).instant();
        jdbc.sql("UPDATE login_session SET login_at=?, absolute_expires_at=? WHERE account_id=?")
                .params(
                        Timestamp.from(now.minusSeconds(60)),
                        Timestamp.from(skew > 0 ? now.plusSeconds(1) : now),
                        a.id())
                .update();
        revoke.execute(now.minusSeconds(5));
        assertThat(store.find(a.id(), false).orElseThrow().sessionId()).isNull();
        assertThat(events("EV-ACC-02")).isEqualTo(skew > 0 ? 1 : 0);
    }

    @Test
    @DisplayName("F-ACC-19 긴급 폐기는 경계 직전만 종료하고 정각과 이후에 발급한 세션은 유지한다")
    void cutoff(@Autowired RevokeSigningSessions revoke) {
        doReturn(now.plusSeconds(3)).when(clock).instant();
        for (int offset : List.of(-1, 0, 1)) {
            var a = staff("DRIVER", "00" + (offset + 2), "시험기사");
            jdbc.sql("UPDATE login_session SET login_at=? WHERE account_id=?")
                    .params(Timestamp.from(now.plus(offset, ChronoUnit.MICROS)), a.id())
                    .update();
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> revoke.execute(now.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        doReturn(now.minusSeconds(3)).when(clock).instant();
        revoke.execute(now);
        assertThat(jdbc.sql("SELECT login_at FROM login_session ORDER BY login_at")
                        .query(Timestamp.class)
                        .list())
                .containsExactly(Timestamp.from(now), Timestamp.from(now.plus(1, ChronoUnit.MICROS)));
        assertThat(events("EV-ACC-02")).isOne();
    }
}
