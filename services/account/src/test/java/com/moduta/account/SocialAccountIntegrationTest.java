package com.moduta.account;

import static com.moduta.account.application.session.StartSocialAuthorization.Purpose.*;
import static com.moduta.account.domain.AccountError.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.*;
import com.moduta.account.application.session.*;
import com.moduta.account.application.session.StartSocialAuthorization.Purpose;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.*;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.user.CurrentUser;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
class SocialAccountIntegrationTest {
    @Autowired
    JdbcClient jdbc;

    @MockitoSpyBean
    java.time.Clock clock;

    @Autowired
    org.springframework.data.redis.core.StringRedisTemplate redis;

    @MockitoSpyBean
    CheckSession check;

    @Autowired
    PersonalData data;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    StartSocialAuthorization start;

    @Autowired
    CompleteSocialAuthorization finish;

    @Autowired
    UnlinkSocialAccount unlink;

    @Autowired
    ConsumeWithdrawalProof consume;

    @MockitoBean
    SocialProvider client;

    @MockitoBean
    Passwords passwords;

    @MockitoSpyBean
    SessionReplica cache;

    private final CurrentUser a = user("alice"), b = user("bravo");

    private static CurrentUser user(String id) {
        return new CurrentUser(id, UserRole.CITIZEN, null, id + "-session", 1L, null, null, null);
    }

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry registry) {
        AdminLoginIntegrationTest.config(registry);
        var key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        CitizenProfileIntegrationTest.cipher(registry);
        var recovery = new byte[32];
        new java.security.SecureRandom().nextBytes(recovery);
        registry.add(
                "moduta.account.protection.recovery.keys.1",
                () -> Base64.getEncoder().encodeToString(recovery));
        registry.add(
                "moduta.account.protection.social.keys.1",
                () -> Base64.getEncoder().encodeToString(key));
    }

    @BeforeEach
    void setup() {
        for (var user : List.of(a, b)) {
            String id = user.userId();
            redis.delete("account:session:" + id);
            jdbc.sql("""
              INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at,session_version)
              VALUES (?,'CITIZEN','ACTIVE',?,'$argon2id$v=19$fixture',now(),1)
              """).params(id, id).update();
            jdbc.sql("""
             INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at)
             VALUES (?,'CITIZEN',?,1,decode('01'||repeat('ee',50),'hex'),now())
             """).params(id, AccountInputs.digest(id)).update();
            jdbc.sql("""
             INSERT INTO login_session(account_id,session_id,session_version,record_no,login_at,absolute_expires_at,is_auto_login)
             VALUES (?,?,1,0,now(),now()+interval '1 day',false)
             """).params(id, user.sessionId()).update();
        }
        when(client.authorizeUrl(anyString(), anyString())).thenReturn("https://example.invalid/authorize");
        when(client.subject(anyString(), anyString(), anyString())).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return inv.getArgument(2, String.class);
        });
        when(passwords.matches(eq("correct"), anyString())).thenReturn(true);
    }

    @Autowired
    StartSecurityAuthorization securityStart;

    @Autowired
    CompleteSecurityAuthorization securityFinish;

    @Autowired
    ReauthenticateCitizen reauth;

    @Autowired
    ReissueRecoveryCode reissue;

    private CompleteSecurityAuthorization.Command authorize(String provider, String purpose) {
        when(client.authorizeUrl(anyString(), anyString()))
                .thenAnswer(inv -> "https://example.invalid/?state=" + inv.getArgument(1, String.class));
        var result = securityStart.execute(new StartSecurityAuthorization.Command(
                provider, purpose, UUID.randomUUID().toString()));
        return new CompleteSecurityAuthorization.Command(
                result.authorizationId(),
                result.authorizationUrl().substring(result.authorizationUrl().indexOf("state=") + 6),
                "member");
    }

    private String reauthenticate(CurrentUser user, String purpose, String proof) {
        return reauth.execute(user, new ReauthenticateCitizen.Command(purpose, proof == null ? "correct" : null, proof))
                .reauthProof();
    }

    private ReissueRecoveryCode.Result replace(CurrentUser user, String proof) {
        var key = IdempotencyKey.of(UUID.randomUUID().toString(), RequestActor.user(user.userId()), null, Map.of());
        return reissue.execute(user, key, new ReissueRecoveryCode.Command(proof));
    }

    @ParameterizedTest
    @ValueSource(strings = {"KAKAO", "NAVER"})
    @DisplayName("API-ACC-87·88·86 두 제공자의 기존 연결만 확인하고 다른 회원·목적·탈퇴 증표와 재사용을 거절한다")
    void securitySocial(String provider) {
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(authorize(provider, "CHANGE")));
        link(provider);
        var callback = authorize(provider, "CHANGE");
        assertThat(count("security_ticket WHERE stage='AUTH' AND expires_at=created_at+interval '5 minutes'"))
                .isOne();
        fails(
                ACC_CODE_NOT_VERIFIED,
                () -> securityFinish.execute(
                        new CompleteSecurityAuthorization.Command(callback.authorizationId(), "wrong", "member")));
        var proof = securityFinish.execute(callback).socialProof();
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(callback));
        fails(ACC_CODE_NOT_VERIFIED, () -> reauthenticate(b, "CHANGE", proof));
        fails(ACC_CODE_NOT_VERIFIED, () -> reauthenticate(a, "REISSUE", proof));
        assertThat(count("security_ticket WHERE stage='SOCIAL' AND expires_at=created_at+interval '10 minutes'"))
                .isOne();
        var changed = reauthenticate(a, "CHANGE", proof);
        assertThat(count("security_ticket WHERE stage='REAUTH' AND expires_at=created_at+interval '10 minutes'"))
                .isOne();
        fails(ACC_CODE_NOT_VERIFIED, () -> reauthenticate(a, "CHANGE", proof));
        fails(ACC_CODE_NOT_VERIFIED, () -> replace(a, changed));
        var recovery = securityFinish.execute(authorize(provider, "RECOVERY")).socialProof();
        fails(ACC_CODE_NOT_VERIFIED, () -> reauthenticate(a, "CHANGE", recovery));
        assertThat(
                        count(
                                "security_ticket WHERE purpose='RECOVERY' AND stage='SOCIAL' AND account_id='alice' AND flow_id IS NOT NULL"))
                .isOne();
        assertThat(count("social_link")).isOne();
        assertThat(count("login_session")).isEqualTo(2);
        assertThat(count("outbox_event")).isEqualTo(2);
    }

    @Test
    @DisplayName("API-ACC-86·84 비밀번호와 소셜 증표는 택일하고 목적·계정·세션·자격 버전·만료를 확인한다")
    void securityBinding() {
        for (var c : List.of(
                new ReauthenticateCitizen.Command("CHANGE", null, null),
                new ReauthenticateCitizen.Command("REISSUE", "correct", "both"),
                new ReauthenticateCitizen.Command("RECOVERY", "correct", null)))
            fails(ACC_INVALID_REQUEST, () -> reauth.execute(a, c));
        fails(
                ACC_CODE_NOT_VERIFIED,
                () -> reauth.execute(a, new ReauthenticateCitizen.Command("CHANGE", "wrong", null)));
        String proof = reauthenticate(a, "REISSUE", null);
        fails(ACC_CODE_NOT_VERIFIED, () -> replace(b, proof));
        jdbc.sql("UPDATE security_ticket SET expires_at=clock_timestamp()").update();
        fails(ACC_CODE_NOT_VERIFIED, () -> replace(a, proof));
        String next = reauthenticate(a, "REISSUE", null);
        jdbc.sql("UPDATE account SET credential_version=credential_version+1 WHERE account_id='alice'")
                .update();
        fails(ACC_CODE_NOT_VERIFIED, () -> replace(a, next));
        String latest = reauthenticate(a, "REISSUE", null);
        jdbc.sql("UPDATE login_session SET session_id='new-session' WHERE account_id='alice'")
                .update();
        fails(ACC_ACCOUNT_NOT_ACTIVE, () -> replace(a, latest));
        var newUser = new CurrentUser("alice", UserRole.CITIZEN, null, "new-session", 1L, null, null, null);
        fails(ACC_CODE_NOT_VERIFIED, () -> replace(newUser, latest));
        assertThat(count("recovery_code")).isZero();
    }

    @Test
    @DisplayName("F-ACC-32~34 소셜 취소·장애·만료와 연결 해제 후 재연결은 이전 인가·증표를 살리지 않는다")
    void securityInvalidation() {
        link("KAKAO");
        var cancelled = authorize("KAKAO", "REISSUE");
        fails(
                ACC_CODE_NOT_VERIFIED,
                () -> securityFinish.execute(new CompleteSecurityAuthorization.Command(
                        cancelled.authorizationId(), cancelled.state(), null)));
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(cancelled));
        var outage = authorize("KAKAO", "REISSUE");
        when(client.subject("KAKAO", outage.state(), "member")).thenThrow(ACC_SOCIAL_PROVIDER_UNAVAILABLE.failure());
        fails(ACC_SOCIAL_PROVIDER_UNAVAILABLE, () -> securityFinish.execute(outage));
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(outage));
        var expired = authorize("KAKAO", "REISSUE");
        var proof = securityFinish.execute(authorize("KAKAO", "REISSUE")).socialProof();
        jdbc.sql("UPDATE security_ticket SET expires_at=clock_timestamp()").update();
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(expired));
        fails(ACC_CODE_NOT_VERIFIED, () -> reauthenticate(a, "REISSUE", proof));
        var pending = authorize("KAKAO", "CHANGE");
        var social = securityFinish.execute(authorize("KAKAO", "REISSUE")).socialProof();
        var issued = reauthenticate(
                a,
                "REISSUE",
                securityFinish.execute(authorize("KAKAO", "REISSUE")).socialProof());
        fails(ACC_CODE_NOT_VERIFIED, () -> reauthenticate(a, "REISSUE", proof()));
        remove();
        link("KAKAO");
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(pending));
        fails(ACC_CODE_NOT_VERIFIED, () -> reauthenticate(a, "REISSUE", social));
        fails(ACC_CODE_NOT_VERIFIED, () -> replace(a, issued));
        assertThat(count("social_link")).isOne();
    }

    @Test
    @DisplayName("F-ACC-34 동시 콜백·소셜 증표 소비·다른 키의 재발급은 각각 한 건만 성공한다")
    void securityRace() {
        link("NAVER");
        var c = authorize("NAVER", "REISSUE");
        var callbacks = ConcurrentCalls.twice(() -> securityFinish.execute(c));
        assertThat(callbacks).filteredOn(r -> r.error() == null).hasSize(1);
        verify(client).subject("NAVER", c.state(), "member");
        var social = callbacks.stream()
                .filter(r -> r.error() == null)
                .findFirst()
                .orElseThrow()
                .value()
                .socialProof();
        var proofs = ConcurrentCalls.twice(() -> reauthenticate(a, "REISSUE", social));
        assertThat(proofs).filteredOn(r -> r.error() == null).hasSize(1);
        var proof = proofs.stream()
                .filter(r -> r.error() == null)
                .findFirst()
                .orElseThrow()
                .value();
        var sibling = reauthenticate(a, "REISSUE", null);
        var responses = ConcurrentCalls.twice(() -> replace(a, proof));
        assertThat(responses).filteredOn(r -> r.error() == null).hasSize(1);
        fails(ACC_CODE_NOT_VERIFIED, () -> replace(a, sibling));
        assertThat(count("recovery_code")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-06' AND payload->>'action'='RECOVERY_CODE_REISSUED'"))
                .isOne();
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='RECOVERY_CODE_REISSUED'"))
                .isOne();
    }

    @Test
    @DisplayName("API-ACC-87·88·86·84 공개 콜백과 시민 전용 재인증, 키 누락·충돌과 중복 응답을 검증한다")
    void securityEndpoints() throws Exception {
        link("KAKAO");
        when(client.authorizeUrl(anyString(), anyString()))
                .thenAnswer(inv -> "https://example.invalid/?state=" + inv.getArgument(1, String.class));
        var startBody = Map.of(
                "provider",
                "KAKAO",
                "purpose",
                "REISSUE",
                "flowId",
                UUID.randomUUID().toString());
        var startResult = securityPost("/account/security-social-authorizations", startBody, null, 200);
        String url = startResult.path("authorizationUrl").asString();
        var callback = Map.of(
                "authorizationId",
                startResult.path("authorizationId").asString(),
                "state",
                url.substring(url.indexOf("state=") + 6),
                "code",
                "member");
        var social = securityPost("/account/security-social-callbacks", callback, null, 200);
        assertThat(social.path("expiresAt").isString()).isTrue();
        var proof = securityPost(
                "/me/account/security-reauths",
                Map.of(
                        "purpose",
                        "REISSUE",
                        "socialProof",
                        social.path("socialProof").asString()),
                null,
                200);
        assertThat(proof.path("expiresAt").isString()).isTrue();
        var body = Map.of("reauthProof", proof.path("reauthProof").asString());
        String path = "/me/account/recovery-codes";
        securityPost(path, body, null, 400);
        securityPost(path, Map.of(), "missing", 400);
        securityPost(path, Map.of("reauthProof", " "), "empty", 400);
        var first = securityPost(path, body, "same", 200);
        assertThat(first.path("result").asString()).isEqualTo("REISSUED");
        assertThat(first.path("recoveryCode").asString()).isNotBlank();
        var replay = securityPost(path, body, "same", 200);
        assertThat(replay.path("result").asString()).isEqualTo("REISSUED");
        assertThat(replay.path("recoveryCode").isString()).isFalse();
        securityPost(path, Map.of("reauthProof", "different"), "same", 409);
        assertThat(count("recovery_code")).isOne();
    }

    private tools.jackson.databind.JsonNode securityPost(
            String path, Map<String, String> body, String key, int statusCode) throws Exception {
        var headers = fromGateway();
        if (path.startsWith("/me/"))
            headers.user(UserRole.CITIZEN, a.userId())
                    .header("X-Session-ID", a.sessionId())
                    .header("X-Session-Version", "1");
        var request = post(path).with(headers).contentType("application/json").content(json.writeValueAsString(body));
        if (key != null) request.header("Idempotency-Key", key);
        var response = mvc.perform(request)
                .andExpect(status().is(statusCode))
                .andReturn()
                .getResponse();
        return json.readTree(response.getContentAsString()).path("data");
    }

    @Test
    @DisplayName("API-ACC-87·88 제공자·절차·복귀 주소를 바꾸거나 로그인 인가를 재사용할 수 없다")
    void securityRedirectAndFlow() {
        fails(
                ACC_INVALID_REQUEST,
                () -> securityStart.execute(new StartSecurityAuthorization.Command(
                        "GITHUB", "CHANGE", UUID.randomUUID().toString())));
        fails(
                ACC_INVALID_REQUEST,
                () -> securityStart.execute(new StartSecurityAuthorization.Command(
                        "NAVER", "LOGIN", UUID.randomUUID().toString())));
        fails(
                ACC_INVALID_REQUEST,
                () -> securityStart.execute(new StartSecurityAuthorization.Command("NAVER", "CHANGE", "bad")));
        String loginId = begin(LOGIN, "KAKAO", null);
        fails(
                ACC_CODE_NOT_VERIFIED,
                () -> securityFinish.execute(new CompleteSecurityAuthorization.Command(loginId, loginId, "member")));
        link("KAKAO");
        var c = authorize("KAKAO", "CHANGE");
        when(client.authorizeUrl("KAKAO", c.state())).thenReturn("https://other.invalid/");
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(c));
        var changed = authorize("KAKAO", "REISSUE");
        jdbc.sql("UPDATE security_ticket SET flow_id=? WHERE stage='AUTH'")
                .param(UUID.randomUUID().toString())
                .update();
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(changed));
        verify(client, never()).subject("KAKAO", changed.state(), "member");
    }

    @Test
    @DisplayName("F-ACC-34 비밀번호 검증 중 자격 변경·탈퇴와 로그인 기한 초과를 차단한다")
    void changedWhileVerifying() {
        doAnswer(inv -> {
                    jdbc.sql("UPDATE account SET credential_version=credential_version+1 WHERE account_id='alice'")
                            .update();
                    return true;
                })
                .when(passwords)
                .matches(eq("stale"), anyString());
        fails(
                ACC_ACCOUNT_NOT_ACTIVE,
                () -> reauth.execute(a, new ReauthenticateCitizen.Command("REISSUE", "stale", null)));
        jdbc.sql("UPDATE login_session SET login_at=now()-interval '601 seconds' WHERE account_id='alice'")
                .update();
        fails(ACC_RECENT_LOGIN_REQUIRED, () -> reauthenticate(a, "REISSUE", null));
        fails(
                ACC_RECENT_LOGIN_REQUIRED,
                () -> reauth.execute(a, new ReauthenticateCitizen.Command("REISSUE", "wrong", null)));
        verify(passwords, never()).matches(eq("wrong"), anyString());
        jdbc.sql("UPDATE account SET status='WITHDRAWING',state_version=state_version+1 WHERE account_id='bravo'")
                .update();
        fails(ACC_ACCOUNT_NOT_ACTIVE, () -> reauthenticate(b, "CHANGE", null));
        assertThat(count("security_ticket")).isZero();
    }

    @Test
    @DisplayName("API-ACC-87·88 설정 장애가 나면 인가를 다시 시작하고, 잘못된 요청 번호나 빈 상태값은 거절한다")
    void securityConfigurationFailure() {
        link("NAVER");
        var c = authorize("NAVER", "RECOVERY");
        fails(
                ACC_INVALID_REQUEST,
                () -> securityFinish.execute(new CompleteSecurityAuthorization.Command("bad", c.state(), "member")));
        fails(
                ACC_INVALID_REQUEST,
                () -> securityFinish.execute(
                        new CompleteSecurityAuthorization.Command(c.authorizationId(), "", "member")));
        doThrow(ACC_SOCIAL_PROVIDER_UNAVAILABLE.failure()).when(client).authorizeUrl(eq("NAVER"), anyString());
        fails(
                ACC_SOCIAL_PROVIDER_UNAVAILABLE,
                () -> securityStart.execute(new StartSecurityAuthorization.Command(
                        "NAVER", "RECOVERY", UUID.randomUUID().toString())));
        fails(ACC_SOCIAL_PROVIDER_UNAVAILABLE, () -> securityFinish.execute(c));
        doReturn("https://example.invalid/?state=" + c.state()).when(client).authorizeUrl("NAVER", c.state());
        fails(ACC_CODE_NOT_VERIFIED, () -> securityFinish.execute(c));
        verify(client, never()).subject("NAVER", c.state(), "member");
        assertThat(count("security_ticket")).isZero();
        assertThat(count("social_link")).isOne();
    }

    private String begin(Purpose purpose, String provider, CurrentUser user) {
        return start.execute(purpose, provider, user).authorizationId();
    }

    private Object callback(Purpose purpose, String state, String code, CurrentUser user) {
        return finish.execute(
                purpose, new CompleteSocialAuthorization.Command(state, code, purpose == LOGIN ? true : null), user);
    }

    private String link(String provider) {
        return ((CompleteSocialAuthorization.Connection) callback(LINK, begin(LINK, provider, a), "member", a))
                .result();
    }

    private String remove() {
        return unlink.execute(a, new UnlinkSocialAccount.Command("KAKAO", "correct"))
                .result();
    }

    private LoginCitizen.Result login(String state) {
        return (LoginCitizen.Result) callback(LOGIN, state, "member", null);
    }

    private String proof() {
        return ((CompleteSocialAuthorization.Proof) callback(WITHDRAWAL, begin(WITHDRAWAL, "KAKAO", a), "member", a))
                .reauthProof();
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private static void fails(AccountError expected, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"KAKAO", "NAVER"})
    @DisplayName("F-ACC-02 기본·A1, F-ACC-27 기본 · 미연결은 생성 없이 종료하고 본인 연결 후 S2로 로그인한다")
    void loginFlow(String provider) {
        assertThat(login(begin(LOGIN, provider, null)).result()).isEqualTo("NOT_LINKED");
        assertThat(count("account")).isEqualTo(2);
        assertThat(count("social_link")).isZero();
        assertThat(count("outbox_event")).isZero();
        assertThat(link(provider)).isEqualTo("LINKED");
        assertThat(login(begin(LOGIN, provider.equals("NAVER") ? "KAKAO" : "NAVER", null))
                        .result())
                .isEqualTo("NOT_LINKED");
        var success = login(begin(LOGIN, provider, null));
        assertThat(success.result()).isEqualTo("LOGGED_IN");
        assertThat(success.session().getAccessToken()).isNotBlank();
        assertThat(jdbc.sql("SELECT is_auto_login FROM login_session WHERE account_id='alice'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("F-ACC-02 A8 · 번호 분리 계정은 세션 대신 일회용 확인값만 받는다")
    void detached() {
        link("KAKAO");
        jdbc.sql("DELETE FROM login_session WHERE account_id='alice'").update();
        jdbc.sql(
                        "UPDATE citizen_profile SET phone_key=null,phone_key_version=null,phone_cipher=null,verified_at=null,phone_detached_at=now() WHERE account_id='alice'")
                .update();
        var result = login(begin(LOGIN, "KAKAO", null));
        assertThat(result.result()).isEqualTo("PHONE_REQUIRED");
        assertThat(result.session()).isNull();
        assertThat(jdbc.sql(
                                "SELECT proof_hash FROM signup_proof WHERE proof_type='REPHONE' AND expires_at>now()+interval '9 minutes'")
                        .query(String.class)
                        .single())
                .isEqualTo(AccountInputs.digest(result.rephoneProof()));
        assertThat(count("login_session")).isOne();
    }

    @Test
    @DisplayName("F-ACC-02 A8·E6 · 세션 교체 직전 번호가 분리되면 로그인 토큰을 내주지 않는다")
    void detachedDuringLogin() {
        link("KAKAO");
        doAnswer(inv -> {
                    jdbc.sql(
                                    "UPDATE citizen_profile SET phone_key=null,phone_key_version=null,phone_cipher=null,verified_at=null,phone_detached_at=now() WHERE account_id='alice'")
                            .update();
                    return true;
                })
                .when(cache)
                .prepare(eq("alice"), anyLong());
        fails(ACC_SESSION_NOT_ISSUED, () -> login(begin(LOGIN, "KAKAO", null)));
        assertThat(count("login_session WHERE session_version>1")).isZero();
        assertThat(login(begin(LOGIN, "KAKAO", null)).result()).isEqualTo("PHONE_REQUIRED");
    }

    @Test
    @DisplayName("F-ACC-02 E6 · 세션 원본 재확인이 실패하면 토큰을 반환하지 않는다")
    void noToken() {
        link("NAVER");
        doThrow(ACC_SESSION_CHECK_UNAVAILABLE.failure()).when(check).execute(any());
        fails(ACC_SESSION_NOT_ISSUED, () -> login(begin(LOGIN, "NAVER", null)));
    }

    @Test
    @DisplayName("F-ACC-27 E7 · 비밀번호 확인 중 자격이 바뀌면 해제하지 않는다")
    void passwordChanged() {
        link("KAKAO");
        doAnswer(inv -> {
                    jdbc.sql("UPDATE account SET credential_version=credential_version+1 WHERE account_id='alice'")
                            .update();
                    return true;
                })
                .when(passwords)
                .matches(eq("correct"), anyString());
        fails(ACC_ACCOUNT_NOT_ACTIVE, this::remove);
        assertThat(count("social_link")).isOne();
        assertThat(count("outbox_event")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-27 A2 · pod 시각이 달라도 해제 기록을 먼저 지워 다른 회원의 선행 인가를 허용하지 않는다")
    void skewedClocks() {
        link("KAKAO");
        var now = clock.instant();
        doReturn(now.plusSeconds(2)).when(clock).instant();
        String pending = begin(LINK, "KAKAO", b);
        doReturn(now.minusSeconds(2)).when(clock).instant();
        remove();
        // 빠른 pod에서 만료 정리가 실행된 뒤 느린 pod로 콜백이 돌아온다.
        doReturn(now.plusSeconds(299)).when(clock).instant();
        begin(LOGIN, "NAVER", null);
        doReturn(now.plusSeconds(295)).when(clock).instant();
        fails(ACC_SOCIAL_AUTH_INVALID, () -> callback(LINK, pending, "member", b));
        assertThat(count("social_link")).isZero();
    }

    @Test
    @DisplayName("F-ACC-27 E2 · pod 시각이 느려도 DB에서 로그인 후 10분이 지난 연결은 시작하지 않는다")
    void recentLoginUsesDatabaseTime() {
        jdbc.sql("UPDATE login_session SET login_at=now()-interval '601 seconds'")
                .update();
        doReturn(clock.instant().minusSeconds(5)).when(clock).instant();
        fails(ACC_RECENT_LOGIN_REQUIRED, () -> begin(LINK, "KAKAO", a));
    }

    @Test
    @DisplayName("F-ACC-27 A2 · 제공자에서 돌아오는 동안 같은 제공자를 연결하고 해제하면 이전 인가를 거절한다")
    void lateCallback() {
        var old = begin(LINK, "KAKAO", a);
        doAnswer(inv -> {
                    link("KAKAO");
                    remove();
                    return "different";
                })
                .when(client)
                .subject("KAKAO", old, "late");
        fails(ACC_SOCIAL_AUTH_INVALID, () -> callback(LINK, old, "late", a));
        assertThat(count("social_link")).isZero();
    }

    @Test
    @DisplayName("F-ACC-02 E2·E6 · 세션 동기화 실패와 탈퇴 처리 중에는 토큰을 주지 않는다")
    void blocked() {
        link("KAKAO");
        doReturn(false).when(cache).prepare(anyString(), anyLong());
        fails(ACC_SESSION_SYNC_FAILED, () -> login(begin(LOGIN, "KAKAO", null)));
        jdbc.sql("UPDATE account SET status='WITHDRAWING' WHERE account_id='alice'")
                .update();
        fails(ACC_WITHDRAWAL_IN_PROGRESS, () -> login(begin(LOGIN, "KAKAO", null)));
        assertThat(count("login_session WHERE session_version>1")).isZero();
    }

    @Test
    @DisplayName("F-ACC-02 E1, F-ACC-27 E1 · 목적·본인·세션 불일치, 만료, 취소, 제공자 장애와 재사용을 거절한다")
    void invalid() {
        String state = begin(LINK, "KAKAO", a);
        fails(ACC_SOCIAL_AUTH_INVALID, () -> login(state));
        fails(ACC_SOCIAL_AUTH_INVALID, () -> callback(LINK, state, "member", b));
        var other = new CurrentUser("alice", UserRole.CITIZEN, null, "another", 1L, null, null, null);
        fails(ACC_SOCIAL_AUTH_INVALID, () -> callback(LINK, state, "member", other));
        jdbc.sql("UPDATE social_ticket SET expires_at=now()").update();
        fails(ACC_SOCIAL_AUTH_INVALID, () -> callback(LINK, state, "member", a));
        String cancel = begin(LINK, "NAVER", a);
        fails(ACC_SOCIAL_AUTH_INVALID, () -> callback(LINK, cancel, "", a));
        fails(ACC_SOCIAL_AUTH_INVALID, () -> callback(LINK, cancel, "member", a));
        String failed = begin(LOGIN, "KAKAO", null);
        doThrow(ACC_SOCIAL_PROVIDER_UNAVAILABLE.failure()).when(client).subject("KAKAO", failed, "member");
        fails(ACC_SOCIAL_PROVIDER_UNAVAILABLE, () -> login(failed));
        fails(ACC_SOCIAL_AUTH_INVALID, () -> login(failed));
        assertThat(count("social_link")).isZero();
        assertThat(count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-ACC-27 E1 · 같은 인가로 동시에 돌아와도 외부 교환과 연결은 한 번만 처리한다")
    void duplicate() {
        String state = begin(LINK, "NAVER", a);
        var outcomes = ConcurrentCalls.twice(() -> callback(LINK, state, "member", a));
        assertThat(outcomes).filteredOn(o -> o.error() == null).hasSize(1);
        verify(client).subject("NAVER", state, "member");
        assertThat(count("outbox_event")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-27 E4 · 다른 두 회원의 동시 연결은 한 회원에게만 귀속된다")
    void owners() {
        String first = begin(LINK, "KAKAO", a), second = begin(LINK, "KAKAO", b);
        var result = ConcurrentCalls.together(
                () -> callback(LINK, first, "member", a), () -> callback(LINK, second, "member", b));
        assertThat(result)
                .filteredOn(o -> o.error() != null)
                .singleElement()
                .satisfies(o -> assertThat(((BusinessException) o.error()).getErrorCode())
                        .isEqualTo(ACC_SOCIAL_LINKED_TO_OTHER));
        assertThat(count("social_link")).isOne();
        assertThat(count("outbox_event")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-27 A1·E3·E5·E6 · 응답 유실 뒤 같은 연결은 유지하고 다른 식별자로 덮어쓰지 않는다")
    void same() throws Exception {
        String same = begin(LINK, "KAKAO", a), other = begin(LINK, "KAKAO", a);
        link("KAKAO");
        jdbc.sql("UPDATE citizen_profile SET phone_cipher=?,name_cipher=? WHERE account_id='alice'")
                .params(
                        data.seal("citizen_profile", "alice", "phone_cipher", "01000000000"),
                        data.seal("citizen_profile", "alice", "name_cipher", "테스트"))
                .update();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/me/account")
                        .with(fromGateway().user(UserRole.CITIZEN, "alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loginMethods.isKakaoLinked").value(true));
        String cause = jdbc.sql("SELECT message_key FROM outbox_event WHERE event_type='EV-ACC-11'")
                .query(String.class)
                .single();
        // 전송 실패 후 공통 발송기가 재시도를 예약한 상태로 중복 요청을 처리한다.
        jdbc.sql(
                        "UPDATE outbox_event SET attempt_count=1,next_attempt_at=now()+interval '10 seconds' WHERE event_type='EV-ACC-11'")
                .update();
        assertThat(callback(LINK, same, "member", a))
                .isEqualTo(new CompleteSocialAuthorization.Connection("ALREADY_LINKED", "KAKAO"));
        assertThat(jdbc.sql(
                                "SELECT payload->>'causeId' FROM outbox_event WHERE event_type='EV-ACC-11' AND status='PENDING' AND attempt_count=1")
                        .query(String.class)
                        .single())
                .isEqualTo(cause);
        fails(ACC_SOCIAL_LINK_EXISTS, () -> callback(LINK, other, "other", a));
        fails(ACC_SOCIAL_LINK_EXISTS, () -> begin(LINK, "KAKAO", a));
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='SOCIAL_LINKED' AND message_key=payload->>'causeId'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-06' AND payload->>'action'='SOCIAL_LINKED'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"provider\":\"NAVER\"}", "{\"provider\":\"UNKNOWN\",\"currentPassword\":\"correct\"}"})
    @DisplayName("API-ACC-95 · 비밀번호 누락과 미지원 제공자를 거절한다")
    void invalidUnlink(String body) throws Exception {
        mvc.perform(post("/me/account/social-links/unlinks")
                        .with(fromGateway()
                                .user(UserRole.CITIZEN, "alice")
                                .header("X-Session-ID", "alice-session")
                                .header("X-Session-Version", "1"))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        assertThat(count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-ACC-27 E2 · 제공자가 응답하기 전에 탈퇴 처리 중이 되면 연결하지 않는다")
    void inactiveDuringCallback() {
        String old = begin(LINK, "NAVER", a);
        doAnswer(inv -> {
                    jdbc.sql("UPDATE account SET status='WITHDRAWING' WHERE account_id='alice'")
                            .update();
                    return "member";
                })
                .when(client)
                .subject("NAVER", old, "member");
        fails(ACC_ACCOUNT_NOT_ACTIVE, () -> callback(LINK, old, "member", a));
        assertThat(count("social_link")).isZero();
        assertThat(count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-ACC-27 E2 · 본인이 다시 로그인한 세션에서는 이전 연결 인가를 확정할 수 없다")
    void replacedSession() {
        var old = begin(LINK, "KAKAO", a);
        jdbc.sql("UPDATE account SET session_version=2 WHERE account_id='alice'")
                .update();
        jdbc.sql("UPDATE login_session SET session_id='new-session',session_version=2 WHERE account_id='alice'")
                .update();
        var next = new CurrentUser("alice", UserRole.CITIZEN, null, "new-session", 2L, null, null, null);
        fails(ACC_ACCOUNT_NOT_ACTIVE, () -> callback(LINK, old, "member", next));
        verify(client, never()).subject(anyString(), anyString(), anyString());
        assertThat(count("social_link")).isZero();
    }

    @Test
    @DisplayName("F-ACC-27 E2 · 연결 확정과 해제 때 최근 로그인과 현재 세션을 다시 본다")
    void recent() {
        link("KAKAO");
        String state = begin(LINK, "NAVER", a);
        jdbc.sql("UPDATE login_session SET login_at=now()-interval '11 minutes'")
                .update();
        fails(ACC_RECENT_LOGIN_REQUIRED, () -> callback(LINK, state, "member", a));
        fails(ACC_RECENT_LOGIN_REQUIRED, this::remove);
        fails(ACC_RECENT_LOGIN_REQUIRED, () -> begin(LINK, "NAVER", a));
        jdbc.sql("UPDATE login_session SET session_id='changed' WHERE account_id='alice'")
                .update();
        fails(ACC_ACCOUNT_NOT_ACTIVE, this::remove);
        assertThat(count("social_link")).isOne();
    }

    @Test
    @DisplayName("F-ACC-02 A2·E7 · 연결 본인만 탈퇴 증표를 한 번 사용하며 세션은 유지한다")
    void withdrawal() {
        fails(ACC_SOCIAL_IDENTITY_MISMATCH, () -> begin(WITHDRAWAL, "KAKAO", a));
        link("KAKAO");
        fails(ACC_SOCIAL_IDENTITY_MISMATCH, () -> callback(WITHDRAWAL, begin(WITHDRAWAL, "KAKAO", a), "other", a));
        String value = proof();
        fails(ACC_SOCIAL_AUTH_INVALID, () -> consume.execute(b, value));
        consume.execute(a, value);
        fails(ACC_SOCIAL_AUTH_INVALID, () -> consume.execute(a, value));
        var expired = proof();
        jdbc.sql("UPDATE social_ticket SET expires_at=now()").update();
        fails(ACC_SOCIAL_AUTH_INVALID, () -> consume.execute(a, expired));
        assertThat(count("login_session WHERE session_id='alice-session'")).isOne();
    }

    @Test
    @DisplayName("F-ACC-27 A2·E7 · 비밀번호를 매번 확인하고 선택한 연결만 해제하며 재연결 전의 증표와 인가는 거절한다")
    void unlinkFlow() {
        link("NAVER");
        link("KAKAO");
        String old = begin(LOGIN, "KAKAO", null), proof = proof(), withdraw = begin(WITHDRAWAL, "KAKAO", a);
        fails(ACC_PASSWORD_MISMATCH, () -> unlink.execute(a, new UnlinkSocialAccount.Command("KAKAO", "wrong")));
        assertThat(remove()).isEqualTo("UNLINKED");
        assertThat(remove()).isEqualTo("ALREADY_UNLINKED");
        verify(passwords, times(2)).matches(eq("correct"), anyString());
        assertThat(count("social_link WHERE provider='NAVER'")).isOne();
        assertThat(count("login_session WHERE session_id='alice-session'")).isOne();
        assertThat(count("outbox_event WHERE payload->'params'->>'action'='SOCIAL_UNLINKED'"))
                .isOne();
        assertThat(count("outbox_event WHERE payload->>'action'='SOCIAL_UNLINKED'"))
                .isOne();
        assertThat(login(begin(LOGIN, "KAKAO", null)).result()).isEqualTo("NOT_LINKED");
        link("KAKAO");
        fails(ACC_SOCIAL_AUTH_INVALID, () -> login(old));
        fails(ACC_SOCIAL_AUTH_INVALID, () -> consume.execute(a, proof));
        fails(ACC_SOCIAL_AUTH_INVALID, () -> callback(WITHDRAWAL, withdraw, "member", a));
    }

    @Test
    @DisplayName("F-ACC-27 A2, F-ACC-02 E1 · S2 준비 중 해제와 재연결이 되면 이전 콜백은 세션을 바꾸지 않는다")
    void race() throws Exception {
        link("KAKAO");
        var waiting = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(inv -> {
                    waiting.countDown();
                    return resume.await(10, TimeUnit.SECONDS);
                })
                .when(cache)
                .prepare(eq("alice"), anyLong());
        String old = begin(LOGIN, "KAKAO", null);
        var result = CompletableFuture.runAsync(() -> login(old));
        try {
            assertThat(waiting.await(10, TimeUnit.SECONDS)).isTrue();
            remove();
            link("KAKAO");
        } finally {
            resume.countDown();
        }
        assertThatThrownBy(result::join).hasCauseInstanceOf(BusinessException.class);
        assertThat(count("login_session WHERE session_id='alice-session'")).isOne();
    }

    @Test
    @DisplayName("API-ACC-05·06·22~25·95 · Gateway 경로별 인가와 콜백 응답을 확인한다")
    void api() throws Exception {
        String links = "/me/account/social-links/",
                withdrawal = "/me/account/withdrawal-reauths/",
                login = "/account/social/login-";
        for (String base : List.of(links, withdrawal, login)) {
            var headers = fromGateway();
            if (!base.equals(login))
                headers.user(UserRole.CITIZEN, a.userId())
                        .header("X-Session-ID", a.sessionId())
                        .header("X-Session-Version", "1");
            String response = mvc.perform(post(base + "authorizations")
                            .with(headers)
                            .contentType("application/json")
                            .content("{\"provider\":\"KAKAO\"}"))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            var state =
                    json.readTree(response).path("data").path("authorizationId").asString();
            var body = new HashMap<String, Object>(Map.of("authorizationId", state, "code", "member"));
            if (base.equals(login)) body.put("isAutoLogin", false);
            var result = mvc.perform(post(base + "callbacks")
                            .with(headers)
                            .contentType("application/json")
                            .content(json.writeValueAsString(body)))
                    .andExpect(status().isOk());
            if (base.equals(links)) result.andExpect(jsonPath("$.data.result").value("LINKED"));
            if (base.equals(withdrawal)) {
                result.andExpect(jsonPath("$.data.reauthProof").isString());
                mvc.perform(post(links + "unlinks")
                                .with(headers)
                                .contentType("application/json")
                                .content("{\"provider\":\"KAKAO\",\"currentPassword\":\"correct\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.result").value("UNLINKED"));
            }
            if (base.equals(login)) result.andExpect(jsonPath("$.data.result").value("NOT_LINKED"));
        }
    }
}
