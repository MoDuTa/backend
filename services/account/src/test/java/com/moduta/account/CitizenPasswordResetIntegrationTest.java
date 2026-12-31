package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.*;
import com.moduta.account.application.session.*;
import com.moduta.account.application.signup.*;
import com.moduta.account.domain.*;
import com.moduta.account.infra.client.OctomoClient;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.user.CurrentUser;
import java.time.*;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.*;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-06 시민 비밀번호 재설정 */
@IntegrationTest
@SpringBootTest(properties = {"spring.data.redis.connect-timeout=5s", "spring.data.redis.timeout=5s"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
class CitizenPasswordResetIntegrationTest {
    static final String PHONE = "01000000000", NAME = "김모두", BIRTH = "1995-04-12";
    static final String LOOKUP = "/account/login-id-lookups",
            RESET = "/account/password-resets",
            START = RESET + "/challenges",
            CHECK = "/account/phone-verifications/checks";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    PersonalData data;

    @Autowired
    StartPasswordReset start;

    @Autowired
    CheckLookupPhone check;

    @Autowired
    StartLoginIdLookup lookup;

    @Autowired
    StartPhoneChallenge signup;

    @Autowired
    ExpireLookupChallenges expire;

    @Autowired
    Passwords passwords;

    @Autowired
    LoginCitizen login;

    @Autowired
    ChangePassword change;

    @Autowired
    LogoutSession logout;

    @Autowired
    SessionTokens tokens;

    @MockitoSpyBean
    SessionReplica replica;

    @MockitoSpyBean
    LoginAudit audit;

    @MockitoBean
    OctomoClient octomo;

    @MockitoSpyBean
    Clock clock;

    private final String user = UUID.randomUUID().toString();
    private final String oldPassword = "Old!8a" + UUID.randomUUID();
    private final String next = "Next!3b" + UUID.randomUUID();

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        CitizenSignupIntegrationTest.keys(registry);
    }

    @BeforeEach
    void setup() {
        when(octomo.arrived(eq(PHONE), anyString())).thenReturn(true);
    }

    private void member() {
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
            VALUES (?,'CITIZEN','ACTIVE','modu2026',?,now())
            """).params(user, passwords.hash(oldPassword)).update();
        jdbc.sql("""
            INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,
               verified_at,identity_key,identity_key_version,identity_key_source,name_cipher,
               birth_date_key,birth_date_key_version,birth_date_cipher)
            VALUES (?,'CITIZEN',?,1,?,now(),?,1,'PHONE_NAME',?,?,1,?)
            """)
                .params(
                        user,
                        data.digest("phone", 1, PHONE),
                        data.seal("citizen_profile", user, "phone_cipher", PHONE),
                        data.digest("identity", 1, "PHONE_NAME", PHONE, NAME),
                        data.seal("citizen_profile", user, "name_cipher", NAME),
                        data.digest("birth-date", 1, "PHONE_BIRTH_DATE", PHONE, BIRTH),
                        data.seal("citizen_profile", user, "birth_date_cipher", BIRTH))
                .update();
    }

    private ResultActions send(String path, Object body) throws Exception {
        return mvc.perform(
                post(path).with(fromGateway()).contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private ResultActions reset(String id, String password) throws Exception {
        return send(RESET, new ResetCitizenPassword.Command("+82 10-0000-0000", id, "김 모　두", BIRTH, password));
    }

    private void rejected(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
    }

    private void unchanged() {
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NOT NULL"))
                .isZero();
        assertThat(
                        count(
                                "SELECT count(*) FROM outbox_event WHERE payload->>'action'='PASSWORD_RESET' OR event_type IN ('EV-ACC-02','EV-ACC-11')"))
                .isZero();
        assertThat(count("SELECT count(*) FROM citizen_profile WHERE phone_key IS NOT NULL"))
                .isOne();
        assertThat(count("SELECT count(*) FROM login_session WHERE refresh_hash IS NOT NULL"))
                .isOne();
        assertThat(passwords.matches(
                        oldPassword,
                        jdbc.sql("SELECT password_hash FROM account")
                                .query(String.class)
                                .single()))
                .isTrue();
    }

    private LoginCitizen.Command credentials(String value) {
        return new LoginCitizen.Command("modu2026", value, true);
    }

    private String verified() {
        var id = start.execute(PHONE).verificationId();
        assertThat(check.execute(id, null).result()).isEqualTo("VERIFIED");
        return id;
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    @Test
    @DisplayName("F-ACC-06 기본 본인 확인 후 한 번만 재설정하고 이전 비밀번호·세션·갱신 수단을 폐기한다")
    void success() throws Exception {
        member();
        var session = login.execute(credentials(oldPassword)).session();
        String previous = jdbc.sql("SELECT session_id FROM login_session")
                .query(String.class)
                .single();
        String id = verified();
        reset(id, next)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("RESET"));
        rejected(reset(id, oldPassword));
        assertThat(check.execute(id, null).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(count("SELECT count(*) FROM account WHERE credential_version=2 AND login_id='modu2026'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM login_session")).isZero();
        assertThat(count("SELECT count(*) FROM session_sync WHERE operation='END'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NOT NULL AND message_cipher IS NULL"))
                .isOne();
        assertThat(jdbc.sql("""
            SELECT payload->>'sessionId' FROM outbox_event WHERE event_type='EV-ACC-02'
              AND message_key=? AND payload->>'roleCode'='CITIZEN' AND payload->>'reason'='PASSWORD_RESET'
            """).param(user).query(String.class).single()).isEqualTo(previous);
        assertThat(
                        count(
                                "SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-06' AND payload->>'action'='PASSWORD_RESET'"))
                .isOne();
        assertThat(jdbc.sql("""
            SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-11' AND payload->>'targetUserId'=?
              AND payload->>'alertType'='ACCOUNT_SECURITY' AND payload->>'priority'='NORMAL'
              AND payload->'params'->>'action'='PASSWORD_RESET'
              AND message_key=payload->>'causeId' AND message_key=payload->>'businessId'
              AND (payload->>'validUntil')::timestamptz-(payload->>'occurredAt')::timestamptz=interval '24 hours'
            """).param(user).query(String.class).single())
                .doesNotContain(id, PHONE, NAME, BIRTH, oldPassword, next);
        assertThatThrownBy(() -> tokens.execute(session.getRefreshToken()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AccountError.ACC_TOKEN_INVALID));
        assertThat(logout.execute(new LogoutSession.Logout(session.getAccessToken(), null)))
                .isEqualTo("NOT_CURRENT");
        assertThatThrownBy(() -> login.execute(credentials(oldPassword)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AccountError.ACC_LOGIN_FAILED));
        assertThat(login.execute(credentials(next)).result()).isEqualTo("LOGGED_IN");
    }

    @ParameterizedTest
    @ValueSource(strings = {"absent", "active", "withdrawing", "first"})
    @DisplayName("F-ACC-06 A1 계정 유무·상태와 무관하게 같은 문자 확인 절차를 제공하고 발급 뒤 가입해도 쓰지 못한다")
    void nonDisclosure(String kind) throws Exception {
        if (!kind.equals("absent") && !kind.equals("first")) member();
        if (kind.equals("withdrawing"))
            jdbc.sql("UPDATE account SET status='WITHDRAWING'").update();
        if (kind.equals("first")) {
            member();
            jdbc.sql("UPDATE account SET status='FIRST_LOGIN',login_id=NULL,password_hash=NULL,joined_at=NULL")
                    .update();
        }
        var response = send(START, Map.of("phone", "+82 10-0000-0000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receiver").value("1666-3538"))
                .andReturn()
                .getResponse();
        var row = json.readTree(response.getContentAsByteArray()).path("data");
        assertThat(row.size()).isEqualTo(5);
        assertThat(row.path("expiresAt").asString()).endsWith("+09:00");
        var id = row.path("verificationId").asString();
        assertThat(Instant.parse(row.path("expiresAt").asString()))
                .isEqualTo(
                        Instant.parse(row.path("resendAvailableAt").asString()).plusSeconds(240));
        send(CHECK, Map.of("verificationId", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("VERIFIED"));
        verify(octomo).arrived(PHONE, row.path("message").asString());
        assertThat(check.execute(id, null).result()).isEqualTo("VERIFIED");
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE message_cipher IS NULL AND used_at IS NULL"))
                .isOne();
        if (kind.equals("active")) {
            reset(id, next).andExpect(status().isOk());
            assertThat(count("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-02'"))
                    .isZero();
        } else {
            if (kind.equals("absent")) member();
            rejected(reset(id, next));
            assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        }
    }

    @Test
    @DisplayName("F-ACC-06 E1 미가입 번호도 동시 시작하면 60초 제한과 Retry-After를 적용한다")
    void throttle() throws Exception {
        var results = ConcurrentCalls.twice(() ->
                send(START, Map.of("phone", PHONE)).andReturn().getResponse().getStatus());
        assertThat(results)
                .allSatisfy(r -> assertThat(r.error()).isNull())
                .extracting(r -> r.value())
                .containsExactlyInAnyOrder(200, 429);
        send(START, Map.of("phone", "010-0000-0000"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("ACC_CODE_RESEND_LIMITED"));
        assertThat(count("SELECT count(*) FROM phone_challenge")).isOne();
    }

    @Test
    @DisplayName("F-ACC-06 E1 한국 날짜 하루 열 번 이후 자정까지 대기하고 아이디 찾기 한도는 별도다")
    void daily() throws Exception {
        var now = Instant.parse("2030-01-01T03:00:00Z");
        for (int i = 0; i < 10; i++) {
            doReturn(now.plusSeconds(60L * i)).when(clock).instant();
            start.execute(PHONE);
        }
        doReturn(now.plusSeconds(600)).when(clock).instant();
        send(START, Map.of("phone", PHONE))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "42600"));
        lookup.execute(PHONE);
        doReturn(Instant.parse("2030-01-01T15:00:00Z")).when(clock).instant();
        start.execute(PHONE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "birth", "missing", "phone", "unchecked"})
    @DisplayName("F-ACC-06 E2 미확인·이름·생년월일·번호 불일치와 기존 생년월일 누락은 같은 오류로 거절한다")
    void mismatch(String reason) throws Exception {
        member();
        login.execute(credentials(oldPassword));
        if (reason.equals("missing"))
            jdbc.sql(
                            "UPDATE citizen_profile SET birth_date_cipher=NULL,birth_date_key=NULL,birth_date_key_version=NULL")
                    .update();
        var id = reason.equals("unchecked") ? start.execute(PHONE).verificationId() : verified();
        rejected(send(
                RESET,
                new ResetCitizenPassword.Command(
                        reason.equals("phone") ? "01000000001" : PHONE,
                        id,
                        reason.equals("name") ? "이모두" : NAME,
                        reason.equals("birth") ? "1994-04-12" : BIRTH,
                        next)));
        unchanged();
    }

    @Test
    @DisplayName("F-ACC-06 E2 다른 목적의 인증은 교환하거나 소비하지 못한다")
    void purpose() throws Exception {
        member();
        var other = lookup.execute(PHONE).verificationId();
        check.execute(other, null);
        rejected(reset(other, next));
        var id = verified();
        rejected(send(LOOKUP, new FindLoginId.Command(PHONE, id, NAME, BIRTH)));
        var signupId = signup.execute(PHONE).verificationId();
        send(CHECK, Map.of("verificationId", signupId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        rejected(reset(signupId, next));
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NOT NULL"))
                .isZero();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-ACC-06 현행 재설정의 로그와 감사·보안 알림에 제안 헤더로 보낸 합성 값이 남지 않는다")
    void proofHeadersStayPrivate(CapturedOutput output) throws Exception {
        member();
        // 기본 설정에서는 설치 헤더를 보내도 수집하지 않는다.
        var key = UUID.randomUUID().toString();
        var nonce = UUID.randomUUID().toString();
        var signature = UUID.randomUUID().toString();
        var response = mvc.perform(post(START)
                        .with(fromGateway())
                        .header("X-Installation-Key", key)
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(Map.of("phone", PHONE))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        var id = json.readTree(response.getContentAsByteArray())
                .path("data")
                .path("verificationId")
                .asString();
        assertThat(check.execute(id, null).result()).isEqualTo("VERIFIED");
        mvc.perform(post(RESET)
                        .with(fromGateway())
                        .header("X-Installation-Nonce", nonce)
                        .header("X-Installation-Signature", signature)
                        .contentType("application/json")
                        .content(
                                json.writeValueAsBytes(new ResetCitizenPassword.Command(PHONE, id, NAME, BIRTH, next))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("RESET"));
        assertThat(
                        count(
                                "SELECT count(*) FROM phone_challenge WHERE installation_cipher IS NOT NULL OR installation_nonces IS NOT NULL"))
                .isZero();
        var events = jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type IN ('EV-ACC-06','EV-ACC-11')")
                .query(String.class)
                .list();
        assertThat(events).hasSize(2);
        assertThat(String.join("\n", events)).doesNotContain(key, nonce, signature);
        assertThat(output.getAll()).doesNotContain(key, nonce, signature);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-06·36 API-ACC-81 확인 뒤 다른 절차에는 결과를 숨기고 원래 절차의 재시도와 소비를 보장한다")
    void verifiedChallengesRemainSeparate(boolean registered) throws Exception {
        if (registered) member();
        var resetId = verified();
        var lookupId = lookup.execute(PHONE).verificationId();
        var lookupCheck = Map.of("verificationId", lookupId, "flowId", lookupId);
        when(octomo.arrived(eq(PHONE), anyString())).thenReturn(false, true);
        send(CHECK, lookupCheck).andExpect(jsonPath("$.data.result").value("PENDING"));
        send(CHECK, lookupCheck).andExpect(jsonPath("$.data.result").value("VERIFIED"));

        for (int i = 0; i < 5; i++) {
            rejected(send(CHECK, Map.of("verificationId", resetId, "flowId", lookupId))
                    .andExpect(jsonPath("$.data.result").doesNotExist()));
            rejected(send(CHECK, Map.of("verificationId", lookupId, "flowId", resetId))
                    .andExpect(jsonPath("$.data.result").doesNotExist()));
        }
        assertThat(count("""
                SELECT count(*) FROM phone_challenge WHERE verified_at IS NOT NULL AND attempt_count=0
                AND invalidated_at IS NULL AND used_at IS NULL
                """)).isEqualTo(2);
        send(CHECK, lookupCheck).andExpect(jsonPath("$.data.result").value("VERIFIED"));
        verify(octomo, times(3)).arrived(eq(PHONE), anyString());
        var identity = new FindLoginId.Command(PHONE, lookupId, NAME, BIRTH);
        if (registered) {
            send(LOOKUP, identity).andExpect(jsonPath("$.data.result").value("FOUND"));
            reset(resetId, next).andExpect(jsonPath("$.data.result").value("RESET"));
        } else {
            rejected(send(LOOKUP, identity).andExpect(jsonPath("$.data.loginId").doesNotExist()));
            rejected(reset(resetId, next));
            assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        }
        rejected(send(LOOKUP, identity).andExpect(jsonPath("$.data.loginId").doesNotExist()));
        send(CHECK, lookupCheck).andExpect(jsonPath("$.data.result").value("CODE_UNUSABLE"));
    }

    @Test
    @DisplayName("F-ACC-06 E2 만료된 요청은 다시 확인하거나 소비할 수 없고 원문도 파기한다")
    void expiry() throws Exception {
        member();
        doReturn(Instant.now().minusSeconds(301)).when(clock).instant();
        var id = start.execute(PHONE).verificationId();
        expire.execute();
        rejected(send(CHECK, Map.of("verificationId", id)));
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE message_cipher IS NOT NULL"))
                .isZero();
        var expired = UUID.randomUUID().toString();
        jdbc.sql("""
            INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,credential_version,
                binding_hash,created_at,verified_at,expires_at)
            SELECT ?,phone_key,1,'RESET',account_id,1,binding_hash,now()-interval '5 minutes',now()-interval '1 minute',now() FROM phone_challenge
            """).param(expired).update();
        rejected(reset(expired, next));
        verifyNoInteractions(octomo);
    }

    @Test
    @DisplayName("F-ACC-06 E2 재발급하면 확인한 이전 요청도 사용할 수 없다")
    void replaced() throws Exception {
        member();
        var old = start.execute(PHONE);
        check.execute(old.verificationId(), null);
        doReturn(old.resendAvailableAt()).when(clock).instant();
        start.execute(PHONE);
        rejected(reset(old.verificationId(), next));
        assertThat(check.execute(old.verificationId(), null).result()).isEqualTo("CODE_UNUSABLE");
    }

    @Test
    @DisplayName("F-ACC-06 E3 형식 오류와 같은 비밀번호는 소비하지 않아 다시 제출할 수 있다")
    void same() throws Exception {
        member();
        login.execute(credentials(oldPassword));
        var id = verified();
        reset(id, "invalid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        reset(id, oldPassword)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_PASSWORD_SAME"));
        unchanged();
        reset(id, next).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-06 E4 문자 확인 장애는 실패로 세지 않고 같은 요청으로 다시 확인한다")
    void pending() throws Exception {
        member();
        var request = start.execute(PHONE);
        when(octomo.arrived(PHONE, request.message())).thenReturn(false, true);
        var body = Map.of("verificationId", request.verificationId());
        send(CHECK, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("PENDING"));
        rejected(reset(request.verificationId(), next));
        assertThat(count("SELECT attempt_count FROM phone_challenge")).isZero();
        send(CHECK, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("VERIFIED"));
        reset(request.verificationId(), next).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-06 R-ACC-04 절차 증빙 불일치 5회째 무효화한다")
    void wrongFlow() throws Exception {
        var id = start.execute(PHONE).verificationId();
        for (int i = 0; i < 5; i++)
            rejected(send(
                    CHECK,
                    Map.of("verificationId", id, "flowId", UUID.randomUUID().toString())));
        assertThat(check.execute(id, null).result()).isEqualTo("CODE_UNUSABLE");
        verifyNoInteractions(octomo);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status", "stateVersion", "credentialVersion"})
    @DisplayName("F-ACC-06 E5 발급 뒤 계정 상태나 자격이 달라지면 기존 세션·번호·비밀번호를 유지한다")
    void changed(String reason) throws Exception {
        member();
        login.execute(credentials(oldPassword));
        var id = verified();
        switch (reason) {
            case "status" -> jdbc.sql("UPDATE account SET status='WITHDRAWING'").update();
            case "stateVersion" ->
                jdbc.sql("UPDATE account SET state_version=state_version+2").update();
            default ->
                jdbc.sql("UPDATE account SET credential_version=credential_version+1")
                        .update();
        }
        reset(id, next)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_RESET_FAILED"));
        unchanged();
    }

    @Test
    @DisplayName("F-ACC-06 E5 세션 종료 준비 중 F-ACC-07 비밀번호 변경이 먼저 끝나면 덮어쓰지 않는다")
    void passwordChangedDuringReset() throws Exception {
        member();
        login.execute(credentials(oldPassword));
        String id = verified();
        var current = jdbc.sql("SELECT session_id,session_version FROM login_session")
                .query((r, n) -> new CurrentUser(
                        user, UserRole.CITIZEN, null, r.getString(1), r.getLong(2), "NORMAL", null, null))
                .single();
        var changed = "Other!2x" + UUID.randomUUID();
        doAnswer(call -> {
                    var prepared = call.callRealMethod();
                    change.execute(current, new ChangePassword.Command(oldPassword, changed));
                    return prepared;
                })
                .when(replica)
                .prepare(eq(user), anyLong());
        reset(id, next)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_RESET_FAILED"));
        assertThat(passwords.matches(
                        changed,
                        jdbc.sql("SELECT password_hash FROM account")
                                .query(String.class)
                                .single()))
                .isTrue();
        assertThat(count("SELECT count(*) FROM login_session")).isOne();
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE invalidated_at IS NOT NULL AND used_at IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-06 기본 세션 준비 중 새 로그인이 먼저 끝나면 최신 세션까지 종료한다")
    void loginDuringReset() throws Exception {
        member();
        login.execute(credentials(oldPassword));
        var id = verified();
        doAnswer(call -> {
                    var prepared = call.callRealMethod();
                    login.execute(credentials(oldPassword));
                    return prepared;
                })
                .doCallRealMethod()
                .when(replica)
                .prepare(eq(user), anyLong());
        reset(id, next).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM login_session")).isZero();
        assertThat(jdbc.sql("SELECT payload->>'reason' FROM outbox_event WHERE event_type='EV-ACC-02'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("NEW_LOGIN", "PASSWORD_RESET");
    }

    @Test
    @DisplayName("F-ACC-06 D-ACC-36 세션 종료 준비 실패 뒤에는 같은 요청으로 재시도할 수 있다")
    void replicaFailure() throws Exception {
        member();
        login.execute(credentials(oldPassword));
        var id = verified();
        doReturn(false, false, false).doCallRealMethod().when(replica).prepare(eq(user), anyLong());
        reset(id, next)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));
        unchanged();
        reset(id, next).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-06 R-ACC-16 E1 본인 대조 키 장애는 인증을 소비하지 않고 복구 후 재시도한다")
    void unavailableKey() throws Exception {
        member();
        login.execute(credentials(oldPassword));
        String id = verified();
        jdbc.sql("UPDATE citizen_profile SET birth_date_key_version=999").update();
        reset(id, next)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        unchanged();
        assertThat(count("SELECT attempt_count FROM phone_challenge")).isZero();
        jdbc.sql("UPDATE citizen_profile SET birth_date_key_version=1").update();
        reset(id, next).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-06 감사 기록 실패 시 인증 소비·비밀번호 변경·세션 종료와 발행 대기가 함께 취소된다")
    void rollback() throws Exception {
        member();
        login.execute(credentials(oldPassword));
        String id = verified();
        doThrow(AccountError.ACC_TEMPORARY_UNAVAILABLE.failure())
                .when(audit)
                .changed(eq("PASSWORD_RESET"), eq(user), eq("CITIZEN"), eq(user), isNull(), any());
        reset(id, next)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        unchanged();
        assertThat(count("SELECT count(*) FROM session_sync WHERE operation='END'"))
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-06 기본 동일 요청을 동시에 제출해도 한 번만 변경하고 이벤트도 한 번씩 기록한다")
    void concurrent() {
        member();
        login.execute(credentials(oldPassword));
        String id = verified();
        var results = ConcurrentCalls.twice(
                () -> reset(id, next).andReturn().getResponse().getStatus());
        assertThat(results)
                .allSatisfy(r -> assertThat(r.error()).isNull())
                .extracting(r -> r.value())
                .containsExactlyInAnyOrder(200, 400);
        assertThat(count("SELECT count(*) FROM account WHERE credential_version=2"))
                .isOne();
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NOT NULL"))
                .isOne();
        assertThat(
                        count(
                                "SELECT count(DISTINCT event_type) FROM outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-11') OR payload->>'action'='PASSWORD_RESET'"))
                .isEqualTo(3);
        assertThat(
                        count(
                                "SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-11') OR payload->>'action'='PASSWORD_RESET'"))
                .isEqualTo(3);
    }
}
