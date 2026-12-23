package com.moduta.account;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.application.session.*;
import com.moduta.account.application.session.dto.LoginAdminCommand;
import com.moduta.account.infra.credential.PasswordVerifier;
import com.moduta.common.testsupport.IntegrationTest;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.ObjectMapper;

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
    void rejected() throws Exception {
        login("invalid")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACC_LOGIN_FAILED"));
        jdbc.sql("UPDATE account SET is_change_required=true,temporary_expires_at=now() WHERE account_id=?")
                .param(id)
                .update();
        login(password).andExpect(jsonPath("$.code").value("ACC_TEMP_PASSWORD_EXPIRED"));
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason='TERMINATED' WHERE account_id=?")
                .param(id)
                .update();
        login(password).andExpect(jsonPath("$.code").value("ACC_TENANT_TERMINATED"));
        assertThat(jdbc.sql("SELECT count(*) FROM login_session WHERE account_id=?")
                        .param(id)
                        .query(Integer.class)
                        .single())
                .isZero();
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
        var cutoff = java.time.Instant.now();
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
        var cutoff = java.time.Instant.now();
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
