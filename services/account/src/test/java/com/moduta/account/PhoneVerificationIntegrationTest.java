package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.session.LoginCitizen;
import com.moduta.account.application.session.ReauthenticateCitizen;
import com.moduta.account.application.signup.ExpireLookupChallenges;
import com.moduta.account.application.signup.StartPhoneVerification;
import com.moduta.account.application.signup.StartPhoneVerification.Command;
import com.moduta.account.domain.AccountInputs;
import com.moduta.account.domain.PersonalData;
import com.moduta.account.infra.client.OctomoClient;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import com.moduta.common.web.user.CurrentUser;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(RedisTestConfiguration.class)
class PhoneVerificationIntegrationTest {
    static final String PATH = "/account/phone-verifications";
    static final String PHONE = "01000000001", OTHER = "01000000002";
    static final String FLOW = "0193d4e7-1da0-7fa4-a501-f4c7b1632322";
    static final String NEXT = "0193d4e7-1da0-7fa4-a501-f4c7b1632323";
    static final Command RECOVERY = new Command(PHONE, "RECOVERY", FLOW, FLOW);

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    StartPhoneVerification start;

    @Autowired
    PersonalData data;

    @Autowired
    LoginCitizen login;

    @Autowired
    ReauthenticateCitizen reauth;

    @Autowired
    ExpireLookupChallenges expire;

    @MockitoBean
    OctomoClient octomo;

    @MockitoBean
    Passwords passwords;

    @MockitoBean
    DatabaseTime time;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        CitizenSignupIntegrationTest.keys(registry);
    }

    @BeforeEach
    void setup() {
        when(time.now()).thenReturn(now);
        when(passwords.matches(eq("correct"), anyString())).thenReturn(true);
    }

    private String proof(boolean detached) {
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at,session_version)
                VALUES ('alice','CITIZEN','ACTIVE','alice','$argon2id$v=19$fixture',now(),1)
                """).update();
        if (detached) {
            jdbc.sql("""
                    INSERT INTO citizen_profile(account_id,role_code,phone_detached_at)
                    VALUES ('alice','CITIZEN',now())
                    """).update();
            return login.execute(new LoginCitizen.Command("alice", "correct", false))
                    .rephoneProof();
        }
        jdbc.sql("""
                INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at)
                VALUES ('alice','CITIZEN',?,1,decode('01'||repeat('ee',50),'hex'),now())
                """).param(data.digest("phone", 1, "01000000000")).update();
        jdbc.sql("""
                INSERT INTO login_session(account_id,session_id,session_version,record_no,login_at,absolute_expires_at,is_auto_login)
                VALUES ('alice','current',1,0,now(),now()+interval '1 day',false)
                """).update();
        return reauthenticate("CHANGE");
    }

    private String reauthenticate(String purpose) {
        var user = new CurrentUser("alice", UserRole.CITIZEN, null, "current", 1L, null, null, null);
        return reauth.execute(user, new ReauthenticateCitizen.Command(purpose, "correct", null))
                .reauthProof();
    }

    private ResultActions send(Object body) throws Exception {
        return send(PATH, body);
    }

    private ResultActions send(String path, Object body) throws Exception {
        return mvc.perform(
                post(path).with(fromGateway()).contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private void rejected(Command c) throws Exception {
        send(c).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-32 기본·A1 API-ACC-86과 08 증표를 계정·자격에 묶고 증표와 번호·세션을 유지한다")
    void change(boolean detached) throws Exception {
        String proof = proof(detached);
        var before = jdbc.sql("SELECT a.*,p.phone_key FROM account a JOIN citizen_profile p USING(account_id)")
                .query()
                .singleRow();
        var command = new Command(PHONE, "CHANGE", FLOW, proof);
        send(command).andExpect(status().isOk());
        rejected(new Command(OTHER, "CHANGE", NEXT, proof));
        rejected(new Command(OTHER, "RECOVERY", FLOW, proof));
        assertThat(
                        count(
                                "phone_challenge c JOIN account a USING(account_id,credential_version) WHERE c.purpose='CHANGE' AND c.used_at IS NULL"))
                .isOne();
        assertThat(jdbc.sql("SELECT a.*,p.phone_key FROM account a JOIN citizen_profile p USING(account_id)")
                        .query()
                        .singleRow())
                .isEqualTo(before);
        assertThat(count("login_session WHERE session_id='current'")).isEqualTo(detached ? 0 : 1);
        assertThat(count(
                        detached
                                ? "signup_proof WHERE proof_type='REPHONE' AND status='ISSUED'"
                                : "security_ticket WHERE stage='REAUTH'"))
                .isOne();
        send(new Command(OTHER, "CHANGE", FLOW, proof)).andExpect(status().isOk());
        assertThat(count("phone_challenge WHERE invalidated_at IS NOT NULL AND message_cipher IS NULL"))
                .isOne();
        assertThat(count("phone_challenge WHERE invalidated_at IS NULL")).isOne();
        send(RECOVERY).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-32 기본·A1 자격 변경과 만료 시각에는 증표로 시작할 수 없다")
    void invalidProof(boolean detached) throws Exception {
        var command = new Command(PHONE, "CHANGE", FLOW, proof(detached));
        var expiry = jdbc.sql("SELECT expires_at FROM " + (detached ? "signup_proof" : "security_ticket"))
                .query((r, n) -> r.getTimestamp(1).toInstant())
                .single();
        when(time.now()).thenReturn(expiry);
        rejected(command);
        when(time.now()).thenReturn(now);
        jdbc.sql("UPDATE account SET credential_version=credential_version+1").update();
        rejected(command);
        assertThat(count("phone_challenge")).isZero();
    }

    @Test
    @DisplayName("F-ACC-32 재발급용 증표와 교체된 세션의 변경용 증표를 거절한다")
    void wrongSessionOrPurpose() throws Exception {
        String proof = proof(false);
        rejected(new Command(PHONE, "CHANGE", FLOW, reauthenticate("REISSUE")));
        jdbc.sql("UPDATE login_session SET session_id='replaced'").update();
        rejected(new Command(PHONE, "CHANGE", FLOW, proof));
        assertThat(count("phone_challenge")).isZero();
    }

    @Test
    @DisplayName("F-ACC-32 소셜 재인증은 원래 흐름과 현재 연결이 모두 일치해야 한다")
    void social() throws Exception {
        String proof = proof(false);
        jdbc.sql("INSERT INTO social_link(provider,subject_key,account_id) VALUES ('KAKAO','subject','alice')")
                .update();
        jdbc.sql("""
                UPDATE security_ticket SET flow_id=?,provider='KAKAO',subject_key='subject',
                    linked_at=(SELECT created_at FROM social_link) WHERE ticket_hash=?
                """).params(FLOW, AccountInputs.digest(proof)).update();
        rejected(new Command(PHONE, "CHANGE", NEXT, proof));
        send(new Command(PHONE, "CHANGE", FLOW, proof)).andExpect(status().isOk());
        jdbc.sql("DELETE FROM social_link").update();
        rejected(new Command(OTHER, "CHANGE", FLOW, proof));
    }

    @Test
    @DisplayName("F-ACC-33 API-ACC-80 복구 절차만 묶어 5분 동안 쓸 문자를 발급하고 번호와 본문을 암호화한다")
    void recovery() throws Exception {
        rejected(new Command(PHONE, "RECOVERY", FLOW, NEXT));
        rejected(new Command(PHONE, "CHANGE", FLOW, FLOW));
        var body = send(new Command("+82 10-0000-0001", "RECOVERY", FLOW, FLOW))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receiver").value("1666-3538"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        var result = json.readTree(body).path("data");
        assertThat(result.size()).isEqualTo(5);
        String id = result.path("verificationId").asString();
        var message = result.path("message").asString();
        assertThat(message).startsWith("MoDuTa ");
        var expires = OffsetDateTime.parse(result.path("expiresAt").asString());
        assertThat(expires.getOffset()).isEqualTo(ZoneOffset.ofHours(9));
        assertThat(expires.toInstant()).isEqualTo(now.plusSeconds(300));
        assertThat(OffsetDateTime.parse(result.path("resendAvailableAt").asString())
                        .toInstant())
                .isEqualTo(now.plusSeconds(60));
        byte[] cipher = jdbc.sql("""
                SELECT message_cipher FROM phone_challenge WHERE challenge_id=? AND purpose='RECOVERY'
                  AND account_id IS NULL AND credential_version IS NULL AND verified_at IS NULL AND used_at IS NULL
                """).param(id).query((r, n) -> r.getBytes(1)).single();
        assertThat(data.open("phone_challenge", id, "message_cipher", cipher)).isEqualTo(PHONE + "\n" + message);
        assertThat(RECOVERY.toString()).doesNotContain(PHONE, FLOW);
        assertThat(count("account")).isZero();
        assertThat(count("login_session")).isZero();
    }

    @Test
    @DisplayName("API-ACC-80 전화번호·목적·절차 형식 오류와 증표 누락은 접수하지 않는다")
    void invalid() throws Exception {
        for (Object command : java.util.List.of(
                new Command("01100000000", "CHANGE", FLOW, FLOW),
                new Command(PHONE, "RESET", FLOW, FLOW),
                new Command(PHONE, null, FLOW, FLOW),
                new Command(PHONE, "RECOVERY", "wrong", "wrong"),
                new Command(PHONE, "RECOVERY", FLOW, "wrong"),
                new Command(PHONE, "CHANGE", FLOW, " "),
                Map.of("phone", PHONE, "purpose", "CHANGE", "flowId", FLOW))) {
            send(command)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        }
        assertThat(count("phone_challenge")).isZero();
    }

    @Test
    @DisplayName("R-ACC-12 같은 번호 동시 발급은 한 번만 접수하고 60초 미만에 남은 초를 올림한다")
    void concurrent() throws Exception {
        var pair = ConcurrentCalls.twice(
                () -> send(RECOVERY).andReturn().getResponse().getStatus());
        assertThat(pair)
                .allSatisfy(r -> assertThat(r.error()).isNull())
                .extracting(r -> r.value())
                .containsExactlyInAnyOrder(200, 429);
        when(time.now()).thenReturn(now.plusMillis(59999));
        send(new Command("010-0000-0001", "RECOVERY", NEXT, NEXT))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value("ACC_CODE_RESEND_LIMITED"));
        when(time.now()).thenReturn(now.plusSeconds(60));
        send(new Command(PHONE, "RECOVERY", NEXT, NEXT)).andExpect(status().isOk());
        assertThat(count("phone_challenge WHERE invalidated_at IS NULL")).isEqualTo(2);
    }

    @Test
    @DisplayName("R-ACC-04 같은 절차에서 다른 번호로 동시에 재발급해도 한 건만 유효하다")
    void sameFlow() {
        var index = new java.util.concurrent.atomic.AtomicInteger();
        var pair = ConcurrentCalls.twice(() ->
                start.execute(index.getAndIncrement() == 0 ? RECOVERY : new Command(OTHER, "RECOVERY", FLOW, FLOW)));
        assertThat(pair).allSatisfy(r -> assertThat(r.error()).isNull());
        assertThat(count("phone_challenge WHERE invalidated_at IS NOT NULL AND message_cipher IS NULL"))
                .isOne();
        assertThat(count("phone_challenge WHERE invalidated_at IS NULL AND message_cipher IS NOT NULL"))
                .isOne();
    }

    @Test
    @DisplayName("R-ACC-12 한국 날짜 열 번째 발급은 자정까지, 자정을 넘겨도 최소 60초를 기다린다")
    void daily() throws Exception {
        var noon = Instant.parse("2030-01-01T03:00:00Z");
        var midnight = noon.plusSeconds(43200);
        for (int i = 0; i < 10; i++) {
            when(time.now()).thenReturn(noon.plusSeconds(60L * i));
            var result = start.execute(RECOVERY);
            if (i == 9) assertThat(result.resendAvailableAt()).isEqualTo(midnight);
            assertThat(result.toString()).doesNotContain(result.message(), PHONE);
        }
        when(time.now()).thenReturn(noon.plusSeconds(600));
        send(RECOVERY).andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "42600"));
        when(time.now()).thenReturn(midnight.minusSeconds(1));
        var other = new Command(OTHER, "RECOVERY", NEXT, NEXT);
        start.execute(other);
        when(time.now()).thenReturn(midnight);
        send(RECOVERY).andExpect(status().isOk());
        send(other).andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "59"));
    }

    @Test
    @DisplayName("F-ACC-32 같은 회원이 같은 절차에서 다시 재인증하면 이전 문자를 폐기한다")
    void newProofSameFlow() throws Exception {
        var first = proof(false);
        send(new Command(PHONE, "CHANGE", FLOW, first)).andExpect(status().isOk());
        when(time.now()).thenReturn(now.plusSeconds(60));
        send(new Command(PHONE, "CHANGE", FLOW, reauthenticate("CHANGE"))).andExpect(status().isOk());
        rejected(new Command(OTHER, "CHANGE", NEXT, first));
        assertThat(count("phone_challenge WHERE invalidated_at IS NULL")).isOne();
        assertThat(count("phone_challenge WHERE invalidated_at IS NOT NULL AND message_cipher IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-32 탈퇴 처리 중이거나 일반 세션 로그인 후 10분을 초과하면 증표가 남아도 거절한다")
    void sessionNoLongerEligible() throws Exception {
        var command = new Command(PHONE, "CHANGE", FLOW, proof(false));
        jdbc.sql("UPDATE login_session SET login_at=?")
                .param(java.sql.Timestamp.from(now.minusSeconds(601)))
                .update();
        rejected(command);
        jdbc.sql("UPDATE login_session SET login_at=?")
                .param(java.sql.Timestamp.from(now))
                .update();
        jdbc.sql("UPDATE account SET status='WITHDRAWING'").update();
        rejected(command);
        assertThat(count("phone_challenge")).isZero();
    }

    @Test
    @DisplayName("F-ACC-24·32·33 만료 시각에 미확인 원문을 파기하고 재발급 집계는 유지한다")
    void expiredMessages() {
        var change = new Command(PHONE, "CHANGE", FLOW, proof(false));
        when(time.now()).thenReturn(now.minusSeconds(300));
        start.execute(change);
        start.execute(RECOVERY);
        expire.execute();
        assertThat(count("phone_challenge WHERE invalidated_at IS NOT NULL AND message_cipher IS NULL"))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-32 다른 계정의 유효한 증표로 같은 절차의 인증 요청을 교체할 수 없다")
    void differentAccount() throws Exception {
        var first = start.execute(new Command(PHONE, "CHANGE", FLOW, proof(false)));
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
                VALUES ('bravo','CITIZEN','ACTIVE','bravo','$argon2id$v=19$fixture',now())
                """).update();
        jdbc.sql("""
                INSERT INTO citizen_profile(account_id,role_code,phone_detached_at)
                VALUES ('bravo','CITIZEN',now())
                """).update();
        var second = login.execute(new LoginCitizen.Command("bravo", "correct", false))
                .rephoneProof();
        rejected(new Command(OTHER, "CHANGE", FLOW, second));
        assertThat(jdbc.sql("SELECT challenge_id FROM phone_challenge WHERE invalidated_at IS NULL")
                        .query(String.class)
                        .single())
                .isEqualTo(first.verificationId());
        send(new Command(OTHER, "CHANGE", NEXT, second)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-32 A1 재로그인으로 교체된 확인값과 번호가 이미 등록된 계정의 확인값은 거절한다")
    void replacedProof() throws Exception {
        var previous = proof(true);
        var latest = login.execute(new LoginCitizen.Command("alice", "correct", false))
                .rephoneProof();
        rejected(new Command(PHONE, "CHANGE", FLOW, previous));
        jdbc.sql("""
                UPDATE citizen_profile SET phone_key=?,phone_key_version=1,phone_cipher=decode('01'||repeat('ee',50),'hex'),
                   verified_at=now(),phone_detached_at=NULL WHERE account_id='alice'
                """).param(data.digest("phone", 1, OTHER)).update();
        rejected(new Command(PHONE, "CHANGE", FLOW, latest));
        assertThat(count("phone_challenge")).isZero();
    }

    private ResultActions check(String id, String flow) throws Exception {
        return send(PATH + "/checks", Map.of("verificationId", id, "flowId", flow));
    }

    private void checkStatus(String id, String expected) throws Exception {
        check(id, FLOW)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value(expected))
                .andExpect(jsonPath("$.data.expiresAt").isString());
    }

    private void missingFlow(String id) throws Exception {
        send(PATH + "/checks", Map.of("verificationId", id))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
    }

    private void wrongFlow(String id, String flow) throws Exception {
        check(id, flow)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CHANGE", "REPHONE", "RECOVERY"})
    @DisplayName("API-ACC-80·81 세 경로 모두 대기 후 문자 일치만 기록하고 재확인에도 절차를 대조한다")
    void confirmation(String route) throws Exception {
        var command = route.equals("RECOVERY")
                ? RECOVERY
                : new Command(PHONE, "CHANGE", FLOW, proof(route.equals("REPHONE")));
        String state = """
                SELECT a.account_id,a.status,a.credential_version,a.session_version,p.phone_key,s.session_id
                FROM account a JOIN citizen_profile p USING(account_id) LEFT JOIN login_session s USING(account_id)
                """;
        var before = jdbc.sql(state).query().listOfRows();
        var response = send(command).andExpect(status().isOk()).andReturn().getResponse();
        var issued = json.readTree(response.getContentAsByteArray()).path("data");
        var id = issued.path("verificationId").asString();
        var message = issued.path("message").asString();
        missingFlow(id);
        check(id, "bad-uuid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        assertThat(count("phone_challenge WHERE attempt_count=0")).isOne();
        wrongFlow(id, id);
        verifyNoInteractions(octomo);
        when(octomo.arrived(PHONE, message)).thenReturn(false, true);
        checkStatus(id, "PENDING");
        assertThat(count(
                        "phone_challenge WHERE attempt_count=1 AND verified_at IS NULL AND message_cipher IS NOT NULL"))
                .isOne();
        check(id, FLOW)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("VERIFIED"))
                .andExpect(jsonPath("$.data.expiresAt")
                        .value(issued.path("expiresAt").asString()));
        missingFlow(id);
        wrongFlow(id, NEXT);
        checkStatus(id, "VERIFIED");
        verify(octomo, times(2)).arrived(PHONE, message);
        assertThat(
                        count(
                                "phone_challenge WHERE attempt_count=1 AND verified_at IS NOT NULL AND used_at IS NULL AND message_cipher IS NULL"))
                .isOne();
        assertThat(jdbc.sql(state).query().listOfRows()).isEqualTo(before);
        assertThat(count("security_ticket WHERE stage='REAUTH'")).isEqualTo(route.equals("CHANGE") ? 1 : 0);
        assertThat(count("signup_proof WHERE proof_type='REPHONE' AND status='ISSUED'"))
                .isEqualTo(route.equals("REPHONE") ? 1 : 0);
        assertThat(count("outbox_event")).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("API-ACC-81 R-ACC-04 변경·복구의 절차 불일치 5회는 무효이며 첫 로그인 전용 경로로 확인할 수 없다")
    void mismatchLimit(boolean change) throws Exception {
        var id = start.execute(change ? new Command(PHONE, "CHANGE", FLOW, proof(false)) : RECOVERY)
                .verificationId();
        send(
                        "/account/first-logins/verifications",
                        Map.of("verificationId", id, "phone", PHONE, "name", "김모두", "birthDate", "1995-04-12"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        for (int i = 0; i < 5; i++) wrongFlow(id, NEXT);
        checkStatus(id, "CODE_UNUSABLE");
        assertThat(
                        count(
                                "phone_challenge WHERE attempt_count=5 AND invalidated_at IS NOT NULL AND message_cipher IS NULL"))
                .isOne();
        verifyNoInteractions(octomo);
    }

    @Test
    @DisplayName("API-ACC-81 F-ACC-33 발급 후 5분이 되면 만료로 거절하고 미확인 문자를 지운다")
    void expiredCheck() throws Exception {
        when(time.now()).thenReturn(now.minusSeconds(300));
        var id = start.execute(RECOVERY).verificationId();
        check(id, FLOW)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
        assertThat(
                        count(
                                "phone_challenge WHERE invalidated_at IS NOT NULL AND message_cipher IS NULL AND verified_at IS NULL"))
                .isOne();
        verifyNoInteractions(octomo);
    }

    @Test
    @DisplayName("API-ACC-81 F-ACC-32 외부 문자 조회 중 번호를 고쳐 재발급하면 늦게 도착한 성공을 버린다")
    void lateResponse() throws Exception {
        var proof = proof(false);
        var original = start.execute(new Command(PHONE, "CHANGE", FLOW, proof));
        when(octomo.arrived(PHONE, original.message())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            start.execute(new Command(OTHER, "CHANGE", FLOW, proof));
            return true;
        });
        checkStatus(original.verificationId(), "CODE_UNUSABLE");
        assertThat(count("phone_challenge WHERE verified_at IS NOT NULL OR used_at IS NOT NULL"))
                .isZero();
        assertThat(count("phone_challenge WHERE invalidated_at IS NULL AND message_cipher IS NOT NULL"))
                .isOne();
    }

    @Test
    @DisplayName("API-ACC-81 F-ACC-33 같은 문자를 동시에 확인해도 확인 결과 하나만 남고 소비하지 않는다")
    void concurrentCheck() {
        var issued = start.execute(RECOVERY);
        when(octomo.arrived(PHONE, issued.message())).thenReturn(true);
        var results = ConcurrentCalls.twice(() -> {
            checkStatus(issued.verificationId(), "VERIFIED");
            return true;
        });
        assertThat(results).allSatisfy(r -> assertThat(r.error()).isNull());
        assertThat(count(
                        "phone_challenge WHERE verified_at IS NOT NULL AND used_at IS NULL AND invalidated_at IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-32 A1 D-ACC-69 서버 시계가 30초 빨라도 DB 발급 시각부터 정확히 10분에 만료된다")
    void rephoneDeadline() throws Exception {
        var issued = now.minusSeconds(30);
        when(time.now()).thenReturn(issued);
        var proof = proof(true);
        assertThat(jdbc.sql("SELECT created_at,expires_at FROM signup_proof WHERE proof_type='REPHONE'")
                        .query((r, n) -> java.util.List.of(
                                r.getTimestamp(1).toInstant(), r.getTimestamp(2).toInstant()))
                        .single())
                .containsExactly(issued, issued.plusSeconds(600));
        when(time.now()).thenReturn(issued.plusSeconds(1));
        send(new Command(PHONE, "CHANGE", FLOW, proof)).andExpect(status().isOk());
        when(time.now()).thenReturn(issued.plusSeconds(600));
        rejected(new Command(OTHER, "CHANGE", FLOW, proof));
        // 이전 방식으로 만료가 길어진 행에서도 최초 요청이 절차 대조 범위를 벗어나면 재사용할 수 없다.
        jdbc.sql("UPDATE signup_proof SET expires_at=expires_at+interval '30 seconds' WHERE proof_type='REPHONE'")
                .update();
        when(time.now()).thenReturn(issued.plusSeconds(602));
        rejected(new Command(OTHER, "CHANGE", NEXT, proof));
        assertThat(count("phone_challenge")).isOne();
    }
}
