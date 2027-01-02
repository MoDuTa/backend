package com.moduta.account;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.port.SessionReplica.Write;
import com.moduta.account.application.session.*;
import com.moduta.account.application.session.dto.LoginAdminCommand;
import com.moduta.account.domain.SessionState.Snapshot;
import com.moduta.account.domain.SessionStore;
import com.moduta.account.infra.credential.PasswordVerifier;
import com.moduta.common.testsupport.IntegrationTest;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@IntegrationTest
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AdminLoginIntegrationTest {
    @Autowired
    GenericContainer<?> redisContainer;

    static final KeyPair PAIR = keyPair();

    static KeyPair keyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry properties) {
        String prefix = "moduta.account.signing.";
        properties.add(
                prefix + "private-key",
                () -> Base64.getEncoder().encodeToString(PAIR.getPrivate().getEncoded()));
        properties.add(prefix + "keys[0].key-id", () -> "fixture");
        properties.add(
                prefix + "keys[0].public-key",
                () -> Base64.getEncoder().encodeToString(PAIR.getPublic().getEncoded()));
        properties.add(prefix + "keys[0].use", () -> "CURRENT");
        properties.add(prefix + "keys[0].valid-from", () -> "2020-01-01T00:00:00Z");
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordVerifier passwords;

    @Autowired
    ObjectMapper json;

    @Autowired
    StringRedisTemplate redis;

    private final String id = UUID.randomUUID().toString();
    private final String loginId = "admin_" + id.substring(0, 8);
    private final String password = UUID.randomUUID().toString();

    @BeforeEach
    void account() {
        // 최초 컨테이너 연결과 서비스의 1초 원본 응답 기한은 별도로 검증한다.
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(5))
                .ignoreExceptionsInstanceOf(RedisConnectionFailureException.class)
                .until(() -> Boolean.FALSE.equals(redis.hasKey("account:session:" + id)));
        jdbc.sql(
                        "INSERT INTO account(account_id,role_code,login_id,status,password_hash) VALUES (?,'CENTRAL_GENERAL',?,'ACTIVE',?)")
                .params(id, loginId, passwords.hash(password))
                .update();
    }

    private org.springframework.test.web.servlet.ResultActions login(String input) throws Exception {
        return mvc.perform(post("/account/logins/admin")
                .with(fromGateway())
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("loginId", loginId, "password", input))));
    }

    private org.springframework.test.web.servlet.ResultActions check(String sid, long version) throws Exception {
        return mvc.perform(post("/internal/account/session-checks")
                .with(fromGateway())
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("accountId", id, "sessionId", sid, "sessionVersion", version))));
    }

    @Test
    @DisplayName("F-ACC-03 로그인과 F-ACC-20 세션·계정 상태 확인은 재로그인 전 토큰을 거절한다")
    void replace() throws Exception {
        var data = json.readTree(login(password)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.isChangeRequired").value(false))
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .path("data");
        SignedJWT jwt = SignedJWT.parse(data.path("accessToken").asString());
        assertThat(jwt.verify(new RSASSAVerifier((RSAPublicKey) PAIR.getPublic())))
                .isTrue();
        String session = jwt.getJWTClaimsSet().getStringClaim("sessionId");
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo(id);
        assertThat(jdbc.sql("SELECT refresh_hash FROM login_session WHERE account_id=?")
                        .param(id)
                        .query(String.class)
                        .single())
                .hasSize(64)
                .isNotEqualTo(data.path("refreshToken").asString());
        redis.delete("account:session:" + id);
        check(session, 1)
                .andExpect(jsonPath("$.data.result").value("VALID"))
                .andExpect(jsonPath("$.data.isLogoutOnly").value(false));
        assertThat(redis.opsForValue().get("account:session:" + id)).contains(session);
        login(password).andExpect(status().isOk());
        check(session, 1).andExpect(jsonPath("$.data.blockReason").value("SESSION_VERSION_OLD"));
    }

    @Test
    @DisplayName("F-ACC-03 로그인 E1·E3·E4 비밀번호와 계정 중지, 임시 비밀번호 만료를 구분한다")
    void rejected(@Autowired Clock clock) throws Exception {
        login("invalid")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_LOGIN_FAILED"))
                .andExpect(jsonPath("$.message").value("아이디 또는 비밀번호를 확인해 주세요."));
        jdbc.sql("UPDATE account SET is_change_required=true,temporary_expires_at=? WHERE account_id=?")
                .params(Timestamp.from(clock.instant().minusSeconds(60)), id)
                .update();
        login(password)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_TEMP_PASSWORD_EXPIRED"))
                .andExpect(jsonPath("$.message").value("임시 비밀번호가 만료됐습니다. 상위 관리자에게 재발급을 요청해 주세요."));
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason='TERMINATED' WHERE account_id=?")
                .param(id)
                .update();
        login(password)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_TERMINATED"))
                .andExpect(jsonPath("$.message").value("운영이 종료된 지자체의 계정입니다."));
        assertThat(jdbc.sql("SELECT count(*) FROM login_session WHERE account_id=?")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-03 로그인 E3 관리자가 사용을 중지한 계정은 상위 관리자에게 문의하도록 안내한다")
    void stoppedByAdmin() throws Exception {
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason='ADMIN' WHERE account_id=?")
                .param(id)
                .update();
        login(password)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_STOPPED"))
                .andExpect(jsonPath("$.message").value("사용이 중지된 계정입니다. 상위 관리자에게 문의해 주세요."));
    }

    @Test
    @DisplayName("F-ACC-03 로그인 A1 임시 비밀번호로 로그인하면 최초 변경만 허용한다")
    void restricted() throws Exception {
        jdbc.sql(
                        "UPDATE account SET is_change_required=true,temporary_expires_at=now()+interval '1 day' WHERE account_id=?")
                .param(id)
                .update();
        login(password)
                .andExpect(jsonPath("$.data.sessionType").value("FIRST_CHANGE_RESTRICTED"))
                .andExpect(jsonPath("$.data.isChangeRequired").value(true));
    }

    @Test
    @DisplayName("F-ACC-19 서명 공개키 제공은 Gateway에만 공개키를 준다")
    void keys() throws Exception {
        mvc.perform(get("/internal/account/signing-keys").with(fromService(TENANT)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/account/signing-keys").with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keys[0].keyId").value("fixture"))
                .andExpect(jsonPath("$.data.keys[0].algorithm").value("RS256"))
                .andExpect(jsonPath("$.data.privateKey").doesNotExist());
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인 E1 원본 조회에 실패하면 일시 오류로 응답한다")
    void sessionCheckUnavailable() throws Exception {
        String sid = loginSession();
        doThrow(new DataAccessResourceFailureException("unavailable"))
                .when(sessions)
                .find(id, false);
        check(sid, 1)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_CHECK_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("잠시 후 다시 시도해 주세요."));
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 Redis 쓰기가 지연돼도 1초 안에 원본 판정을 반환한다")
    void slowRedisDoesNotBlockSessionCheck() throws Exception {
        login(password).andExpect(status().isOk());
        String session = jdbc.sql("SELECT session_id FROM login_session WHERE account_id=?")
                .param(id)
                .query(String.class)
                .single();
        redis.delete("account:session:" + id);
        assertThat(redisContainer
                        .execInContainer("redis-cli", "CLIENT", "PAUSE", "3000", "WRITE")
                        .getStdout()
                        .strip())
                .isEqualTo("OK");
        try {
            Assertions.assertTimeout(java.time.Duration.ofSeconds(1), () -> {
                check(session, 1)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.result").value("VALID"));
            });
        } finally {
            redisContainer.execInContainer("redis-cli", "CLIENT", "UNPAUSE");
        }
    }

    @Autowired
    com.moduta.account.application.session.SyncSessions sync;

    @Autowired
    com.moduta.account.application.session.RevokeSigningSessions revoke;

    private String loginSession() throws Exception {
        login(password).andExpect(status().isOk());
        return jdbc.sql("SELECT session_id FROM login_session WHERE account_id=?")
                .param(id)
                .query(String.class)
                .single();
    }

    @Test
    @DisplayName("F-ACC-03 로그인 감사 EV-ACC-06은 교체와 함께 한 번만 저장하고 자격 정보는 남기지 않는다")
    void audit() throws Exception {
        login("invalid").andExpect(status().isUnauthorized());
        String sid = loginSession();
        var rows = jdbc.sql("""
     SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-06' AND topic='central.account.audit-recorded'
     AND payload->>'action'='LOGIN' AND payload->>'actorId'=? AND payload->>'auditId'=message_key
     AND status='PENDING' AND schema_version=1 AND payload->>'result'='SUCCESS'
     """).param(id).query(String.class).list();
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst()).doesNotContain(password, loginId, sid, "refresh", "Token");
    }

    @Autowired
    SessionReplica replica;

    @MockitoSpyBean
    SessionStore sessions;

    private final String key = "account:session:" + id;

    private Snapshot current() {
        return sessions.find(id, false).orElseThrow().current(Instant.now());
    }

    private void checkRepair(String sid, String damaged, String expected) throws Exception {
        redis.opsForValue().set(key, damaged);
        check(sid, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("VALID"));
        assertThat(redis.opsForValue().get(key)).as(damaged).isEqualTo(expected);
        assertThat(redis.getExpire(key)).isPositive();
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 순번 누락·손상 및 읽을 수 없는 사본을 복구한다")
    void repairRecordNumber() throws Exception {
        String sid = loginSession();
        String expected = json.writeValueAsString(current());
        var copy = json.readValue(expected, ObjectNode.class);
        copy.put("needsSourceCheck", "invalid");
        checkRepair(sid, copy.toString(), expected);
        copy.remove("needsSourceCheck");
        copy.remove("recordNo");
        checkRepair(sid, copy.toString(), expected);
        for (String data : List.of("null", "false", "\"bad\"", "1.5", "{}", "[]")) {
            copy.set("recordNo", json.readTree(data));
            checkRepair(sid, copy.toString(), expected);
        }
        for (String data : List.of("{", "null", "[]", "true")) checkRepair(sid, data, expected);
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 API-ACC-57 조회로 같은 순번의 불완전한 VALID 사본을 복구한다")
    void repairRequiredFields() throws Exception {
        String sid = loginSession();
        String expected = json.writeValueAsString(current());
        for (String field : List.of(
                "sessionAbsoluteExpiresAt",
                "result",
                "accountId",
                "sessionId",
                "sessionVersion",
                "sessionType",
                "isLogoutOnly",
                "roleCode",
                "accountStatus")) {
            var copy = json.readValue(expected, ObjectNode.class);
            copy.remove(field);
            checkRepair(sid, copy.toString(), expected);
            copy.putNull(field);
            checkRepair(sid, copy.toString(), expected);
            copy.put(field, " ");
            checkRepair(sid, copy.toString(), expected);
        }
        assertThat(replica.publish(current())).isEqualTo(Write.CURRENT);
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 소속 지자체와 청구 담당자 로그인 버전을 해당 역할에서만 복구한다")
    void repairRoleFields() {
        for (String role : List.of("DRIVER", "TENANT_MASTER", "TENANT_GENERAL", "BILLING_OPERATOR")) {
            boolean billing = role.equals("BILLING_OPERATOR");
            var source = Snapshot.builder()
                    .accountId(id)
                    .result("VALID")
                    .accountStatus("ACTIVE")
                    .sessionId(UUID.randomUUID().toString())
                    .sessionVersion(1L)
                    .recordNo(1L)
                    .sessionAbsoluteExpiresAt(Instant.now().plusSeconds(300))
                    .sessionType("NORMAL")
                    .isLogoutOnly(false)
                    .roleCode(role)
                    .tenantId(billing ? null : "001")
                    .loginStateVersion(billing ? 0L : null)
                    .build();
            var copy = json.readValue(json.writeValueAsString(source), ObjectNode.class);
            copy.putNull(billing ? "loginStateVersion" : "tenantId");
            redis.opsForValue().set(key, copy.toString());
            assertThat(replica.publish(source)).as(role).isEqualTo(Write.APPLIED);
            assertThat(redis.opsForValue().get(key)).isEqualTo(json.writeValueAsString(source));
            assertThat(replica.publish(source)).isEqualTo(Write.CURRENT);
        }
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 정상 사본의 TTL과 같은 순번의 BLOCKED 판정을 유지한다")
    void keepCompleteReplica() throws Exception {
        loginSession();
        var source = current();
        var copy = json.readValue(json.writeValueAsString(source), ObjectNode.class);
        copy.remove("tenantId");
        copy.remove("loginStateVersion");
        for (String value : List.of(
                copy.toString(),
                json.writeValueAsString(source),
                json.writeValueAsString(Snapshot.builder()
                        .accountId(id)
                        .recordNo(1L)
                        .result("BLOCKED")
                        .blockReason("SESSION_EXPIRED")
                        .build()))) {
            redis.opsForValue().set(key, value, Duration.ofMinutes(2));
            assertThat(replica.prepare(id, 1)).isFalse();
            assertThat(replica.publish(source)).isEqualTo(Write.CURRENT);
            assertThat(redis.opsForValue().get(key)).isEqualTo(value);
            assertThat(redis.getExpire(key)).isBetween(1L, 120L);
        }
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 변경 중 표시와 교체 후 새 사본을 지연된 쓰기로 덮지 않는다")
    void delayedPublication() throws Exception {
        String first = loginSession();
        var previous = current();
        String partial = "{\"recordNo\":1,\"result\":\"VALID\"}";
        redis.opsForValue().set(key, partial);
        assertThat(replica.prepare(id, 1)).isFalse();
        assertThat(redis.opsForValue().get(key)).isEqualTo(partial);
        jdbc.sql(
                        "UPDATE session_sync SET applied_at=now()-interval '2 minutes',recheck_at=now()-interval '1 minute' WHERE account_id=?")
                .param(id)
                .update();
        // 새 세션의 DB 변경이 커밋되기 전 다른 연결에서 이전 세션을 조회하고 동기화한다.
        doAnswer(call -> {
                    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                        executor.submit(() -> {
                                    String marker = redis.opsForValue().get(key);
                                    assertThat(marker).contains("needsSourceCheck");
                                    check(first, 1)
                                            .andExpect(jsonPath("$.data.result").value("VALID"));
                                    assertThat(replica.publish(previous)).isEqualTo(Write.NEWER);
                                    sync.execute();
                                    assertThat(jdbc.sql(
                                                            "SELECT verified_at IS NULL FROM session_sync WHERE account_id=? AND record_no=1")
                                                    .param(id)
                                                    .query(Boolean.class)
                                                    .single())
                                            .isTrue();
                                    assertThat(redis.opsForValue().get(key)).isEqualTo(marker);
                                    return null;
                                })
                                .get(10, TimeUnit.SECONDS);
                    }
                    return call.callRealMethod();
                })
                .when(auditLog)
                .record(any(), any());
        String second = loginSession();
        String updated = redis.opsForValue().get(key);
        assertThat(updated).contains(second).doesNotContain(first, "needsSourceCheck");
        assertThat(replica.publish(previous)).isEqualTo(Write.NEWER);
        assertThat(replica.prepare(id, 2)).isFalse();
        check(first, 1).andExpect(jsonPath("$.data.result").value("BLOCKED"));
        assertThat(redis.opsForValue().get(key)).isEqualTo(updated);
        redis.opsForValue().set(key, partial);
        assertThat(replica.publish(current())).isEqualTo(Write.APPLIED);
        assertThat(redis.opsForValue().get(key)).isEqualTo(updated);
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 동기화 재확인 때 같은 순번의 손상도 복구한 뒤 마감한다")
    void syncPartialReplica() throws Exception {
        loginSession();
        redis.opsForValue().set(key, "{\"recordNo\":1,\"result\":\"VALID\"}");
        jdbc.sql(
                        "UPDATE session_sync SET applied_at=now()-interval '2 minutes',recheck_at=now()-interval '1 minute' WHERE account_id=?")
                .param(id)
                .update();
        sync.execute();
        assertThat(redis.opsForValue().get(key)).isEqualTo(json.writeValueAsString(current()));
        assertThat(jdbc.sql("SELECT verified_at IS NOT NULL FROM session_sync WHERE account_id=?")
                        .param(id)
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 더 높은 순번과 시각이 손상된 변경 표시를 보호한다")
    void repairDoesNotPreemptChange() throws Exception {
        String sid = loginSession();
        for (String value : List.of(
                "{\"recordNo\":2,\"result\":\"VALID\"}",
                "{\"recordNo\":\"2\",\"result\":\"VALID\"}",
                "{\"recordNo\":2,\"needsSourceCheck\":true,\"markedAt\":\"invalid\"}",
                "{\"needsSourceCheck\":true}")) {
            redis.opsForValue().set(key, value);
            check(sid, 1)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.recordNo").value(1));
            assertThat(redis.opsForValue().get(key)).isEqualTo(value);
        }
        assertThat(replica.prepare(id, 2)).isTrue();
        assertThat(replica.publish(current())).isEqualTo(Write.NEWER);
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 확정되지 않은 오래된 표시보다 높은 순번으로 복구한다")
    void staleMarker() throws Exception {
        var sid = loginSession();
        String key = "account:session:" + id;
        redis.opsForValue()
                .set(key, "{\"needsSourceCheck\":true,\"recordNo\":2,\"markedAt\":\"2020-01-01T00:00:00Z\"}");
        check(sid, 1).andExpect(jsonPath("$.data.recordNo").value(3));
        assertThat(redis.opsForValue().get(key)).contains(sid).doesNotContain("needsSourceCheck");
        assertThat(jdbc.sql("SELECT record_no FROM login_session WHERE account_id=?")
                        .param(id)
                        .query(Long.class)
                        .single())
                .isEqualTo(3);
    }

    @Test
    @DisplayName("F-ACC-20 세션·계정 상태 확인은 반영 실패와 성공 후 유실을 복구하고 재확인을 한 번만 마감한다")
    void repair() throws Exception {
        var sid = loginSession();
        String key = "account:session:" + id;
        redis.delete(key);
        jdbc.sql(
                        "UPDATE session_sync SET applied_at=null,recheck_at=null,next_attempt_at=now()-interval '1 minute' WHERE account_id=?")
                .param(id)
                .update();
        sync.execute();
        assertThat(redis.opsForValue().get(key)).contains(sid);
        redis.delete(key);
        jdbc.sql(
                        "UPDATE session_sync SET applied_at=now()-interval '2 minutes',recheck_at=now()-interval '1 minute' WHERE account_id=?")
                .param(id)
                .update();
        sync.execute();
        sync.execute();
        assertThat(redis.opsForValue().get(key)).contains(sid);
        assertThat(jdbc.sql("SELECT count(*) FROM session_sync WHERE account_id=? AND verified_at IS NOT NULL")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-19 서명 공개키 제공은 긴급 폐기 기준 이전 세션을 한 번만 종료한다")
    void revoked() throws Exception {
        var sid = loginSession();
        var cutoff = jdbc.sql("SELECT clock_timestamp()")
                .query(Timestamp.class)
                .single()
                .toInstant();
        revoke.execute(cutoff);
        revoke.execute(cutoff);
        check(sid, 1).andExpect(jsonPath("$.data.result").value("BLOCKED"));
        assertThat(redis.opsForValue().get("account:session:" + id))
                .contains("BLOCKED")
                .doesNotContain(sid);
        assertThat(jdbc.sql("SELECT count(*) FROM session_sync WHERE account_id=? AND operation='END'")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-19 긴급 폐기 시 유효한 시민과 배송기사의 세션 종료만 한 번씩 알린다")
    void revokeNotifiesOnlyLivePushSessions() throws Exception {
        loginSession();
        for (String account : List.of("citizen", "driver", "expired")) {
            boolean driver = account.equals("driver");
            jdbc.sql("""
                    INSERT INTO account(account_id,role_code,tenant_id,login_id,status,password_hash)
                    VALUES (?,?,?,?,'ACTIVE',?)
                    """)
                    .params(
                            account,
                            driver ? "DRIVER" : "CITIZEN",
                            driver ? "001" : null,
                            account,
                            passwords.hash(password))
                    .update();
            jdbc.sql("""
                    INSERT INTO login_session(account_id,tenant_id,session_id,session_version,record_no,login_at,absolute_expires_at,is_auto_login)
                    SELECT account_id,tenant_id,account_id,session_version,record_no,now()-interval '2 hours',
                        now() + CASE WHEN account_id='expired' THEN -interval '1 hour' ELSE interval '1 hour' END,false
                    FROM account WHERE account_id=?
                    """).param(account).update();
        }
        var cutoff = jdbc.sql("SELECT clock_timestamp()")
                .query(Timestamp.class)
                .single()
                .toInstant();
        revoke.execute(cutoff);
        revoke.execute(cutoff);
        assertThat(jdbc.sql("SELECT count(*) FROM login_session")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("""
                SELECT payload->>'sessionId' || '/' || (payload->>'roleCode') || '/' || (payload->>'reason')
                FROM outbox_event WHERE event_type='EV-ACC-02' AND payload->>'accountId'=message_key
                """).query(String.class).list())
                .containsExactlyInAnyOrder("citizen/CITIZEN/SIGNING_KEY_REVOKED", "driver/DRIVER/SIGNING_KEY_REVOKED");
    }

    @MockitoSpyBean
    LoginAudit auditLog;

    @Autowired
    LoginAdmin adminLogin;

    @Test
    @DisplayName("F-ACC-03 로그인 감사 발행 대기 저장 실패 시 세션 교체와 동기화 작업도 롤백한다")
    void rollbackOnOutboxError() throws Exception {
        var first = loginSession();
        doThrow(new org.springframework.dao.DataIntegrityViolationException("outbox unavailable"))
                .when(auditLog)
                .record(any(), any());
        var command =
                LoginAdminCommand.builder().loginId(loginId).password(password).build();
        assertThatThrownBy(() -> adminLogin.execute(command))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        check(first, 1).andExpect(jsonPath("$.data.result").value("VALID"));
        assertThat(jdbc.sql("SELECT count(*) FROM session_sync WHERE account_id=?")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload->>'actorId'=?")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isOne();
    }
}
