package com.moduta.account;

import static com.moduta.account.domain.AccountError.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.session.*;
import com.moduta.account.application.signup.*;
import com.moduta.account.domain.*;
import com.moduta.account.infra.client.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.user.CurrentUser;
import com.nimbusds.jwt.SignedJWT;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.*;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-32 시민 전화번호 변경 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
@Sql("/sql/migration/registrations.sql")
class PhoneChangeIntegrationTest {
    static final String OLD = "01000000001",
            NEW = "01000000002",
            PENDING = "01000000000",
            NAME = "김모두",
            BIRTH = "1995-04-12";
    private final String password = "Test!1x" + UUID.randomUUID();

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    PersonalData data;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    ReauthenticateCitizen reauth;

    @Autowired
    LoginCitizen login;

    @Autowired
    SessionStore sessions;

    @Autowired
    Passwords passwords;

    @Autowired
    StartFirstLogin start;

    @Autowired
    VerifyFirstLogin verify;

    @Autowired
    SubmitFirstLoginConsent consent;

    @Autowired
    CompleteFirstLogin complete;

    @MockitoBean
    OctomoClient octomo;

    @MockitoBean
    PolicyClient policy;

    @MockitoSpyBean
    AccountSecurityNotice notices;

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        CitizenSignupIntegrationTest.keys(registry);
    }

    @BeforeEach
    void setup() {
        var key = phone(PENDING);
        var name = data.digest("identity", 1, "PHONE_NAME", PENDING, NAME);
        jdbc.sql("UPDATE citizen_profile SET phone_key=?,phone_cipher=?,identity_key=?")
                .params(key, data.seal("citizen_profile", "pending", "phone_cipher", PENDING), name)
                .update();
        jdbc.sql("UPDATE migration_match SET phone_key=?,identity_key=?")
                .params(key, name)
                .update();
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 day' WHERE tenant_id='001'")
                .update();
        citizen("alice", OLD);
    }

    private String phone(String number) {
        return data.digest("phone", 1, number);
    }

    private void citizen(String id, String number) {
        redis.delete("account:session:" + id);
        jdbc.sql("""
          INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at,session_version)
          VALUES (?,'CITIZEN','ACTIVE',?,?,now()-interval '1 day',1)
          """).params(id, id, passwords.hash(password)).update();
        jdbc.sql("""
          INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at,
            identity_key_source,identity_key,identity_key_version,birth_date_key,birth_date_key_version,name_cipher,birth_date_cipher)
          VALUES (?,'CITIZEN',?,1,?,now(),'PHONE_NAME',?,1,?,1,?,?)
          """)
                .params(
                        id,
                        phone(number),
                        data.seal("citizen_profile", id, "phone_cipher", number),
                        data.digest("identity", 1, "PHONE_NAME", number, NAME),
                        data.digest("birth-date", 1, "PHONE_BIRTH_DATE", number, BIRTH),
                        data.seal("citizen_profile", id, "name_cipher", NAME),
                        data.seal("citizen_profile", id, "birth_date_cipher", BIRTH))
                .update();
        jdbc.sql("""
            INSERT INTO login_session(account_id,session_id,session_version,record_no,login_at,absolute_expires_at,is_auto_login)
            VALUES (?,?,1,0,now(),now()+interval '1 day',false)
            """).params(id, id + "-session").update();
    }

    private String proof(String id, String purpose) {
        return reauth.execute(
                        new CurrentUser(id, UserRole.CITIZEN, null, id + "-session", 1L, null, null, null),
                        new ReauthenticateCitizen.Command(purpose, password, null))
                .reauthProof();
    }

    private void detachPhone() {
        jdbc.sql("DELETE FROM login_session WHERE account_id='alice'").update();
        jdbc.sql("""
            UPDATE citizen_profile SET phone_key=NULL,phone_key_version=NULL,phone_cipher=NULL,phone_detached_at=now(),
              verified_at=NULL,identity_key_source=NULL,identity_key=NULL,identity_key_version=NULL,birth_date_key=NULL,
              birth_date_key_version=NULL WHERE account_id='alice'
            """).update();
    }

    private String detached() {
        detachPhone();
        return login.execute(new LoginCitizen.Command("alice", password, false)).rephoneProof();
    }

    // 만료·증표 불일치·경합처럼 발급 절차만으로 만들 수 없는 상태도 준비한다.
    private String verified(String id, String number, String proof, String kind) {
        String uuid = UUID.randomUUID().toString();
        String binding = AccountInputs.digest("CHANGE/" + UUID.randomUUID()).substring(0, 32)
                + AccountInputs.digest(proof).substring(0, 32);
        var created = Instant.now().minusSeconds(kind.equals("expired") ? 300 : 1);
        jdbc.sql("""
            INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,credential_version,
              binding_hash,verified_at,created_at,expires_at,message_cipher)
            VALUES (?,?,1,?,?,1,?,?,?,?,?)
            """)
                .params(uuid, phone(number), kind.equals("reset") ? "RESET" : "CHANGE", id, binding)
                .param(kind.equals("unverified") ? null : java.sql.Timestamp.from(created))
                .params(java.sql.Timestamp.from(created), java.sql.Timestamp.from(created.plusSeconds(300)))
                .param(
                        kind.equals("unverified")
                                ? data.seal("phone_challenge", uuid, "message_cipher", "pending")
                                : null)
                .update();
        return uuid;
    }

    private ChangeCitizenPhone.Command command(String id, String number) {
        var proof = proof(id, "CHANGE");
        return new ChangeCitizenPhone.Command(number, verified(id, number, proof, "verified"), proof);
    }

    private ResultActions send(String id, String key, ChangeCitizenPhone.Command body) throws Exception {
        return send(id, id + "-session", 1L, key, body);
    }

    private ResultActions send(String id, String session, long version, String key, ChangeCitizenPhone.Command body)
            throws Exception {
        var request = post("/me/account/phone-changes")
                .with(fromGateway()
                        .user(UserRole.CITIZEN, id)
                        .header("X-Session-ID", session)
                        .header("X-Session-Version", Long.toString(version)))
                .contentType("application/json")
                .content(json.writeValueAsBytes(body));
        if (key != null) request.header("Idempotency-Key", key);
        return mvc.perform(request);
    }

    private ResultActions register(String number, String verification, String proof) throws Exception {
        return mvc.perform(post("/account/phone-registrations")
                .with(fromGateway())
                .contentType("application/json")
                .content(json.writeValueAsBytes(new RegisterCitizenPhone.Command(number, verification, proof))));
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private ResultActions request(String path, Object body) throws Exception {
        var headers = fromGateway();
        if (path.startsWith("/me/"))
            headers.user(UserRole.CITIZEN, "alice")
                    .header("X-Session-ID", "alice-session")
                    .header("X-Session-Version", "1");
        return mvc.perform(
                post(path).with(headers).contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private String issueProof(boolean detached) throws Exception {
        ResultActions issued;
        if (detached) {
            detachPhone();
            issued = request("/account/logins/citizen", new LoginCitizen.Command("alice", password, false))
                    .andExpect(jsonPath("$.data.result").value("PHONE_REQUIRED"))
                    .andExpect(jsonPath("$.data.session").doesNotExist());
        } else {
            issued = request(
                    "/me/account/security-reauths", new ReauthenticateCitizen.Command("CHANGE", password, null));
        }
        var response = issued.andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray())
                .path("data")
                .path(detached ? "rephoneProof" : "reauthProof")
                .asString();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-32 API-ACC-80·81에서 발급한 CHANGE 문자를 확인한 뒤에만 82·91에서 번호와 이관 건을 한 번 확정한다")
    void confirmedChange(boolean detached) throws Exception {
        var proof = issueProof(detached);
        var flow = UUID.randomUUID().toString();
        String path = "/account/phone-verifications";
        var response = request(path, new StartPhoneVerification.Command(PENDING, "CHANGE", flow, proof))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        var issued = json.readTree(response.getContentAsByteArray()).path("data");
        var id = issued.path("verificationId").asString();
        var message = issued.path("message").asString();
        var check = Map.of("verificationId", id, "flowId", flow);
        when(octomo.arrived(PENDING, message)).thenReturn(false, true);
        request(path + "/checks", check)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("PENDING"));
        var change = new ChangeCitizenPhone.Command(PENDING, id, proof);
        (detached ? register(PENDING, id, proof) : send("alice", "before", change))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
        assertThat(count("account WHERE account_id='pending' AND status='FIRST_LOGIN'"))
                .isOne();
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isZero();

        request(path + "/checks", check)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("VERIFIED"));
        (detached ? register(PENDING, id, proof) : send("alice", "confirmed", change))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value(detached ? "REGISTERED" : "CHANGED"))
                .andExpect(jsonPath("$.data.isMigrationLinked").value(true))
                .andExpect(jsonPath("$.data.session").doesNotExist());
        request(path + "/checks", check)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CODE_UNUSABLE"));
        if (detached) {
            register(PENDING, id, proof)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_REPHONE_PROOF_INVALID"));
        } else {
            send("alice", "confirmed", change)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("CHANGED"))
                    .andExpect(jsonPath("$.data.isMigrationLinked").value(true));
        }
        changed(PENDING);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-02'")).isEqualTo(detached ? 0 : 1);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12' AND payload->>'previousUserId'='pending'"))
                .isEqualTo(2);
        assertThat(count("migration_request WHERE account_id='alice' AND first_login_event_id IS NOT NULL"))
                .isEqualTo(2);
        verify(octomo, times(2)).arrived(PENDING, message);
    }

    private void changed(String number) {
        assertThat(jdbc.sql("""
            SELECT count(*) FROM citizen_profile WHERE account_id='alice' AND phone_key=? AND identity_key=?
              AND birth_date_key=? AND verified_at IS NOT NULL AND phone_detached_at IS NULL
            """)
                        .params(
                                phone(number),
                                data.digest("identity", 1, "PHONE_NAME", number, NAME),
                                data.digest("birth-date", 1, "PHONE_BIRTH_DATE", number, BIRTH))
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(
                        count(
                                "account WHERE account_id='alice' AND credential_version=2 AND joined_at<now()-interval '1 hour'"))
                .isOne();
        assertThat(count("login_session WHERE account_id='alice'")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='PHONE_CHANGED'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-06' AND payload->>'action'='PHONE_CHANGED'"))
                .isOne();
        assertThat(count("phone_challenge WHERE purpose='CHANGE' AND used_at IS NOT NULL"))
                .isOne();
    }

    @Test
    @DisplayName("API-ACC-82 동시 요청과 세션 종료 뒤 재전송은 한 번만 번호를 바꾸고 같은 결과를 돌려준다")
    void replay() throws Exception {
        var body = command("alice", NEW);
        send("alice", null, body).andExpect(status().isBadRequest());
        var pair = ConcurrentCalls.twice(
                () -> send("alice", "same", body).andReturn().getResponse().getStatus());
        assertThat(pair).allMatch(out -> out.error() == null && out.value() == 200);
        send("alice", "same", body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CHANGED"))
                .andExpect(jsonPath("$.data.isMigrationLinked").value(false));
        send("alice", "same", new ChangeCitizenPhone.Command(OLD, body.verificationId(), body.reauthProof()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_KEY_CONFLICT"));
        changed(NEW);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-02' AND payload->>'reason'='PHONE_CHANGED'"))
                .isOne();
        assertThat(count("session_sync WHERE operation='END'")).isOne();
    }

    @Test
    @DisplayName("API-ACC-82 번호 변경 응답을 잃고 같은 회원이 다시 로그인해 재전송하면 최초 결과와 새 세션을 유지한다")
    void replayAfterLogin() throws Exception {
        var body = command("alice", PENDING);
        var first = send("alice", "lost", body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CHANGED"))
                .andExpect(jsonPath("$.data.isMigrationLinked").value(true))
                .andReturn()
                .getResponse();
        changed(PENDING);
        assertThat(sessions.find("alice", false)
                        .orElseThrow()
                        .check("alice-session", 1, Instant.now())
                        .result())
                .isEqualTo("BLOCKED");

        var response = request("/account/logins/citizen", new LoginCitizen.Command("alice", password, false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.session.sessionType").value("NORMAL"))
                .andReturn()
                .getResponse();
        var token = json.readTree(response.getContentAsByteArray())
                .at("/data/session/accessToken")
                .asString();
        var claims = SignedJWT.parse(token).getJWTClaimsSet();
        var session = claims.getStringClaim("sessionId");
        long version = claims.getLongClaim("sessionVersion");
        assertThat(claims.getSubject()).isEqualTo("alice");
        assertThat(session).isNotEqualTo("alice-session");
        assertThat(version).isGreaterThan(1L);
        int events = count("outbox_event");

        // RT-GWY-68이 새 토큰에서 전달하는 회원 번호와 세션만 바꾼다.
        var replay = send(claims.getSubject(), session, version, "lost", body)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertThat(json.readTree(replay.getContentAsByteArray()).path("data"))
                .isEqualTo(json.readTree(first.getContentAsByteArray()).path("data"));
        var current = sessions.find("alice", false).orElseThrow();
        assertThat(current.check(session, version, Instant.now()).result()).isEqualTo("VALID");
        assertThat(current.credentialVersion()).isEqualTo(2L);
        assertThat(count("outbox_event")).isEqualTo(events);
    }

    @Test
    @DisplayName("F-ACC-32 동일 번호는 문자와 증표만 사용하고 세션과 자격을 유지한다")
    void same() throws Exception {
        var body = command("alice", OLD);
        send("alice", "same", body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("UNCHANGED"));
        send("alice", "again", body).andExpect(status().isBadRequest());
        assertThat(count("account WHERE account_id='alice' AND credential_version=1"))
                .isOne();
        assertThat(count("login_session")).isOne();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isOne();
    }

    @Test
    @DisplayName("API-ACC-91 로그인 확인값으로 한 번만 등록하며 세션을 발급하지 않는다")
    void registerOnce() throws Exception {
        var proof = detached();
        var id = verified("alice", NEW, proof, "verified");
        register(NEW, id, proof)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("REGISTERED"))
                .andExpect(jsonPath("$.data.isMigrationLinked").value(false))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());
        register(NEW, id, proof)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_REPHONE_PROOF_INVALID"));
        changed(NEW);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-02'")).isZero();
        assertThat(login.execute(new LoginCitizen.Command("alice", password, false))
                        .result())
                .isEqualTo("LOGGED_IN");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "expired",
                "unverified",
                "reset",
                "number",
                "proof",
                "version",
                "purpose",
                "user",
                "recent",
                "withdrawal"
            })
    @DisplayName("API-ACC-82 문자·증표·자격 버전·회원·최근 로그인·탈퇴 상태를 확정 직전에 대조한다")
    void invalid(String kind) throws Exception {
        if (kind.equals("user")) citizen("bravo", "01000000003");
        var proof = proof(kind.equals("user") ? "bravo" : "alice", kind.equals("purpose") ? "REISSUE" : "CHANGE");
        var id = verified("alice", NEW, kind.equals("proof") ? "other" : proof, kind);
        if (kind.equals("version"))
            jdbc.sql("UPDATE account SET credential_version=2 WHERE account_id='alice'")
                    .update();
        if (kind.equals("recent"))
            jdbc.sql("UPDATE login_session SET login_at=now()-interval '11 minutes'")
                    .update();
        if (kind.equals("withdrawal"))
            jdbc.sql("UPDATE account SET status='WITHDRAWING' WHERE account_id='alice'")
                    .update();
        var code = switch (kind) {
            case "recent" -> ACC_RECENT_LOGIN_REQUIRED;
            case "withdrawal" -> ACC_ACCOUNT_NOT_ACTIVE;
            default -> ACC_CODE_NOT_VERIFIED;
        };
        send("alice", "reject", new ChangeCitizenPhone.Command(kind.equals("number") ? OLD : NEW, id, proof))
                .andExpect(status().is(code.getStatus()))
                .andExpect(jsonPath("$.code").value(code.name()));
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isZero();
        assertThat(count("login_session WHERE account_id='alice'")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "unverified", "proof", "version", "registered", "deadline"})
    @DisplayName("API-ACC-91 문자 미확인·만료와 확인값의 대상·버전·10분 경계·기존 번호 오류를 구분한다")
    void invalidRegistration(String kind) throws Exception {
        var proof = detached();
        var id = verified("alice", NEW, kind.equals("proof") ? "wrong" : proof, kind);
        if (kind.equals("version"))
            jdbc.sql("UPDATE account SET credential_version=2 WHERE account_id='alice'")
                    .update();
        if (kind.equals("deadline"))
            jdbc.sql("UPDATE signup_proof SET expires_at=now(),created_at=now()-interval '10 minutes'")
                    .update();
        if (kind.equals("registered"))
            jdbc.sql("""
            UPDATE citizen_profile SET phone_key=?,phone_key_version=1,phone_cipher=?,phone_detached_at=NULL,verified_at=now(),
            identity_key_source='PHONE_NAME',identity_key=repeat('c',64),identity_key_version=1,birth_date_key=repeat('d',64),birth_date_key_version=1
            WHERE account_id='alice'
            """)
                    .params(phone(OLD), data.seal("citizen_profile", "alice", "phone_cipher", OLD))
                    .update();
        var code = Set.of("expired", "unverified").contains(kind) ? ACC_CODE_NOT_VERIFIED : ACC_REPHONE_PROOF_INVALID;
        register(NEW, id, proof)
                .andExpect(status().is(code.getStatus()))
                .andExpect(jsonPath("$.code").value(code.name()));
        assertThat(count("signup_proof WHERE status='ISSUED'")).isOne();
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "JOINING", "WITHDRAWING", "birth", "sameBirth", "mismatch", "ended"})
    @DisplayName("F-ACC-32 A2 다른 계정 점유·생년월일 미등록·지역 일부 불일치·종료 대기이면 양쪽 상태를 보존한다")
    void denied(String reason) throws Exception {
        var target = PENDING;
        if (Set.of("ACTIVE", "JOINING", "WITHDRAWING").contains(reason)) {
            citizen("bravo", NEW);
            jdbc.sql(
                            "UPDATE account SET status=?,joined_at=CASE WHEN ?='JOINING' THEN NULL ELSE joined_at END WHERE account_id='bravo'")
                    .params(reason, reason)
                    .update();
            target = NEW;
        }
        if (reason.equals("sameBirth")) target = OLD;
        if (reason.equals("birth") || reason.equals("sameBirth"))
            jdbc.sql(
                            "UPDATE citizen_profile SET birth_date_key=NULL,birth_date_key_version=NULL,birth_date_cipher=NULL WHERE account_id='alice'")
                    .update();
        if (reason.equals("mismatch"))
            jdbc.sql(
                            "UPDATE migration_match SET birth_date_key=repeat('e',64),birth_date_key_version=1 WHERE tenant_id='002'")
                    .update();
        if (reason.equals("ended"))
            jdbc.sql("UPDATE tenant_followup SET ended_at=now() WHERE tenant_id='001'")
                    .update();
        send("alice", "denied", command("alice", target))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_PHONE_UNAVAILABLE"));
        preserved();
    }

    @Test
    @DisplayName("F-ACC-32 문자 인증 전에 다른 계정의 번호 점유 여부를 드러내지 않는다")
    void unauthorized() throws Exception {
        citizen("bravo", NEW);
        var id = UUID.randomUUID().toString();
        send("alice", "missing", new ChangeCitizenPhone.Command(NEW, id, "invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
        var proof = detached();
        register(NEW, id, proof)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("API-ACC-91 A2 점유 중인 번호와 일부 불일치 건을 거절하고 번호 재인증 확인값을 보존한다")
    void registrationConflict(boolean occupied) throws Exception {
        if (occupied) citizen("bravo", NEW);
        else
            jdbc.sql("UPDATE migration_match SET identity_key=repeat('f',64) WHERE tenant_id='002'")
                    .update();
        var proof = detached();
        String number = occupied ? NEW : PENDING;
        register(number, verified("alice", number, proof, "verified"), proof)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_PHONE_UNAVAILABLE"));
        assertThat(count("signup_proof WHERE proof_type='REPHONE' AND status='ISSUED'"))
                .isOne();
        assertThat(count("migration_request WHERE status='REGISTERED' AND account_id='pending'"))
                .isEqualTo(2);
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isZero();
    }

    @Test
    @DisplayName("F-ACC-32 기본 3단계 새 번호로 접수된 가입 대기는 다시 대조하고 종전 계정 인수와 구분한다")
    void waiting() throws Exception {
        waitingSource("wait", "e");
        waitingSource("wait2", "f");
        send("alice", "waiting", command("alice", NEW))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isMigrationLinked").value(false));
        assertThat(
                        count(
                                "migration_request WHERE first_result='WAITING' AND account_id='alice' AND final_result='LINKED'"))
                .isEqualTo(2);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12' AND payload->>'previousUserId' IS NULL"))
                .isOne();
        assertThat(count("""
            outbox_event WHERE event_type='EV-ACC-12' AND tenant_id='001'
              AND payload->'accountRequestIds'='["wait","wait2"]'::jsonb
            """)).isOne();
    }

    private void waitingSource(String source, String hash) {
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,retention_years,
                retention_final_id,retention_previous_id,retention_source_version,phone_cipher,name_cipher)
            VALUES (?,'001','SYS',?,3,'f1','roster','v1',?,?)
            """)
                .params(
                        source,
                        hash.repeat(64),
                        data.seal("migration_source", source, "phone_cipher", NEW),
                        data.seal("migration_source", source, "name_cipher", NAME))
                .update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
            VALUES ('001',?,'001',?,1,?,1,'CLEAR',?)
            """)
                .params(source, phone(NEW), data.digest("identity", 1, "PHONE_NAME", NEW, NAME), hash.repeat(64))
                .update();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,status)
            VALUES (?,'001','batch','001',?,?,'WAITING','WAITING')
            """).params(source, source, hash.repeat(64)).update();
    }

    private void preserved() {
        assertThat(count(
                        "migration_request WHERE status='REGISTERED' AND account_id='pending' AND hold_reason IS NULL"))
                .isEqualTo(2);
        assertThat(count("migration_source WHERE account_id='pending'")).isEqualTo(2);
        assertThat(count("login_session WHERE account_id='alice'")).isOne();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isZero();
        assertThat(count("security_ticket WHERE stage='REAUTH'")).isOne();
        assertThat(jdbc.sql("SELECT phone_key FROM citizen_profile WHERE account_id='alice'")
                        .query(String.class)
                        .single())
                .isEqualTo(phone(OLD));
        assertThat(jdbc.sql("SELECT phone_key FROM citizen_profile WHERE account_id='pending'")
                        .query(String.class)
                        .single())
                .isEqualTo(phone(PENDING));
    }

    @Test
    @DisplayName("F-ACC-32 A3 개시 전후 두 지역의 원요청·참조 요청을 넘겨받고 진행 중 동의를 정리한다")
    void handover() throws Exception {
        approved();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,
                first_result,final_result,status,account_id,original_request_id)
            SELECT 'ref',tenant_id,migration_id,check_id,source_id,input_hash,'LINKED','LINKED',status,account_id,request_id
            FROM migration_request WHERE tenant_id='002'
            """).update();
        var body = command("alice", PENDING);
        for (int i = 0; i < 2; i++)
            send("alice", "transfer", body)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.isMigrationLinked").value(true));
        changed(PENDING);
        assertThat(count("account WHERE account_id='pending'")).isZero();
        assertThat(count("first_login_application")).isZero();
        assertThat(count("signup_proof")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-01' AND payload->>'userId'='pending'"))
                .isOne();
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='MIGRATION_LINKED'"))
                .isOne();
        assertThat(count("migration_source WHERE account_id='alice'")).isEqualTo(2);
        assertThat(count("migration_request WHERE account_id='alice' AND final_result='CREATED'"))
                .isOne();
        assertThat(count("""
            migration_request r JOIN outbox_event o ON r.first_login_event_id=o.event_id
            WHERE o.event_type='EV-ACC-12' AND r.tenant_id=o.tenant_id AND o.payload->>'previousUserId'='pending'
              AND o.payload->>'userId'='alice' AND (o.payload->>'completedAt')::timestamptz=r.first_login_completed_at
              AND o.payload->'accountRequestIds'=CASE r.tenant_id WHEN '001' THEN '["001"]'::jsonb ELSE '["002","ref"]'::jsonb END
            """)).isEqualTo(3);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12'")).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    @DisplayName("API-ACC-91 D-ACC-80 만료된 불일치 건은 종료하고 모두 만료돼도 번호를 등록한다")
    void expiry(int expired) throws Exception {
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '4 years' WHERE tenant_id::int<=?")
                .param(expired)
                .update();
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE tenant_id='001'")
                .update();
        var proof = detached();
        register(PENDING, verified("alice", PENDING, proof, "verified"), proof)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isMigrationLinked").value(expired == 1));
        changed(PENDING);
        assertThat(
                        count(
                                "migration_request WHERE close_reason='RETENTION_EXPIRED' AND account_id IS NULL AND first_login_event_id IS NULL"))
                .isEqualTo(expired);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12'")).isEqualTo(2 - expired);
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='MIGRATION_LINKED'"))
                .isEqualTo(2 - expired);
    }

    @Test
    @DisplayName("F-ACC-32 A3 마지막 보안 알림 저장 실패 시 번호·기존 세션·이관·증표 소비를 모두 되돌린다")
    void rollback() throws Exception {
        var body = command("alice", PENDING);
        doThrow(ACC_TEMPORARY_UNAVAILABLE.failure())
                .when(notices)
                .notifyOwner(eq("alice"), anyString(), any(), eq("MIGRATION_LINKED"));
        send("alice", "rollback", body).andExpect(status().isServiceUnavailable());
        preserved();
    }

    @Test
    @DisplayName("F-ACC-32 서로 다른 두 회원이 한 번호를 동시에 요청하면 한 명만 변경한다")
    void race() {
        citizen("bravo", "01000000003");
        var a = command("alice", NEW);
        var b = command("bravo", NEW);
        var pair = ConcurrentCalls.together(
                () -> send("alice", "a", a).andReturn().getResponse().getStatus(),
                () -> send("bravo", "b", b).andReturn().getResponse().getStatus());
        assertThat(pair).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(200, 409);
        assertThat(count("login_session")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-02'")).isOne();
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isOne();
    }

    private CompleteFirstLogin.Command approved() {
        when(octomo.arrived(eq(PENDING), anyString())).thenReturn(true);
        when(policy.record(any())).thenAnswer(i -> {
            PolicyClient.Request r = i.getArgument(0);
            return ApiResponse.of(
                    new PolicyClient.Recorded(r.signupRequestId(), r.accountId(), "RECORDED", Instant.now()));
        });
        var result = verify.execute(
                new VerifyFirstLogin.Command(PENDING, start.execute(PENDING).verificationId(), NAME, BIRTH));
        var choices = new SignupCitizen.Consent(
                "FIRST_LOGIN",
                result.flowId(),
                "list",
                List.of(new PolicyClient.Choice("v1", "TERMS_OF_SERVICE", true)));
        consent.execute(new SubmitFirstLoginConsent.Command(result.firstLoginProof(), choices));
        return new CompleteFirstLogin.Command(result.firstLoginProof(), "move001", password);
    }

    @Test
    @DisplayName("F-ACC-32 A3 첫 로그인과 번호 변경 중 한쪽만 확정한다")
    void firstLoginRace() {
        var first = approved();
        var body = command("alice", PENDING);
        var pair = ConcurrentCalls.together(
                () -> {
                    try {
                        return complete.execute(first).result();
                    } catch (BusinessException e) {
                        assertThat(e.getErrorCode()).isIn(ACC_FIRST_LOGIN_PROOF_INVALID, ACC_FIRST_LOGIN_UNAVAILABLE);
                        return "CLOSED";
                    }
                },
                () -> "" + send("alice", "race", body).andReturn().getResponse().getStatus());
        boolean transferred = count("account WHERE account_id='pending'") == 0;
        assertThat(pair)
                .extracting(ConcurrentCalls.Outcome::value)
                .containsExactlyInAnyOrder(transferred ? "CLOSED" : "COMPLETED", transferred ? "200" : "409");
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12'")).isEqualTo(2);
        assertThat(count("migration_request WHERE first_login_event_id IS NOT NULL"))
                .isEqualTo(2);
    }
}
