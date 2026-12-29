package com.moduta.account;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.signup.*;
import com.moduta.account.domain.PersonalData;
import com.moduta.account.infra.client.OctomoClient;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.*;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.*;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-36 시민 아이디 찾기 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
class LoginIdLookupIntegrationTest {
    static final String PHONE = "01000000000", NAME = "김모두", BIRTH = "1995-04-12";
    static final String LOOKUP = "/account/login-id-lookups",
            START = LOOKUP + "/challenges",
            CHECK = "/account/phone-verifications/checks";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @MockitoSpyBean
    PersonalData data;

    @Autowired
    StartLoginIdLookup start;

    @Autowired
    CheckLookupPhone check;

    @Autowired
    StartPhoneChallenge signup;

    @Autowired
    PhoneVerification signupCheck;

    @Autowired
    ExpireLookupChallenges expire;

    @MockitoBean
    OctomoClient octomo;

    @MockitoSpyBean
    Clock clock;

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        CitizenSignupIntegrationTest.keys(registry);
    }

    @BeforeEach
    void setup() {
        when(octomo.arrived(eq(PHONE), anyString())).thenReturn(true);
    }

    private void member(boolean first) {
        if (first)
            jdbc.sql("INSERT INTO account(account_id,role_code,status) VALUES ('user1','CITIZEN','FIRST_LOGIN')")
                    .update();
        else jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
                VALUES ('user1','CITIZEN','ACTIVE','modu2026','$argon2id$v=19$fixture',now())
                """).update();
        jdbc.sql("""
            INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,
               verified_at,identity_key,identity_key_version,identity_key_source,name_cipher,
               birth_date_key,birth_date_key_version,birth_date_cipher)
            VALUES ('user1','CITIZEN',?,1,?,now(),?,1,'PHONE_NAME',?,?,1,?)
            """)
                .params(
                        data.digest("phone", 1, PHONE),
                        data.seal("citizen_profile", "user1", "phone_cipher", PHONE),
                        data.digest("identity", 1, "PHONE_NAME", PHONE, NAME),
                        data.seal("citizen_profile", "user1", "name_cipher", NAME),
                        data.digest("birth-date", 1, "PHONE_BIRTH_DATE", PHONE, BIRTH),
                        data.seal("citizen_profile", "user1", "birth_date_cipher", BIRTH))
                .update();
    }

    private ResultActions send(String path, Object body) throws Exception {
        return mvc.perform(
                post(path).with(fromGateway()).contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private ResultActions find(String id) throws Exception {
        return send(LOOKUP, new FindLoginId.Command(PHONE, id, "김 모　두", BIRTH));
    }

    private String verified() {
        var id = start.execute(PHONE).verificationId();
        assertThat(check.execute(id, null).result()).isEqualTo("VERIFIED");
        return id;
    }

    private void rejected(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"))
                .andExpect(jsonPath("$.data.loginId").doesNotExist());
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-36 기본·E2 발급과 문자 확인은 계정 유무를 구분하지 않고 최종 대조에만 아이디를 준다")
    void flow(boolean registered) throws Exception {
        if (registered) member(false);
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
        if (registered)
            find(id).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("FOUND"))
                    .andExpect(jsonPath("$.data.loginId").value("modu2026"));
        else rejected(find(id));
        rejected(find(id).andExpect(jsonPath("$.message").value("일치하는 계정이 없습니다.")));
        assertThat(check.execute(id, null).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NOT NULL"))
                .isOne();
        assertThat(count("SELECT count(*) FROM login_session")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(registered ? 1 : 0);
        if (registered)
            assertThat(jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-06'")
                            .query(String.class)
                            .single())
                    .contains("LOGIN_ID_LOOKUP", "user1")
                    .doesNotContain(NAME, BIRTH, PHONE, "modu2026", id);
    }

    @Test
    @DisplayName("F-ACC-36 기본 같은 인증으로 동시 조회하면 한 건만 아이디와 감사를 얻는다")
    void concurrent() {
        member(false);
        var id = verified();
        var results =
                ConcurrentCalls.twice(() -> find(id).andReturn().getResponse().getStatus());
        assertThat(results)
                .allSatisfy(r -> assertThat(r.error()).isNull())
                .extracting(r -> r.value())
                .containsExactlyInAnyOrder(200, 400);
        assertThat(count("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-06'"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-36 E1 미가입 번호도 동시 시작하면 60초 제한과 Retry-After를 적용한다")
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
    @DisplayName("F-ACC-36 E1 한국 날짜 하루 열 번 이후 자정까지 대기하고 가입 한도는 별도다")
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
        signup.execute(PHONE);
        doReturn(Instant.parse("2030-01-01T15:00:00Z")).when(clock).instant();
        start.execute(PHONE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "birth", "missing", "version", "phone"})
    @DisplayName("F-ACC-36 E2 불일치·생년월일 미등록·자격 변경은 한 번만 대조하고 번호·계정은 유지한다")
    void mismatch(String reason) throws Exception {
        member(false);
        if (reason.equals("missing"))
            jdbc.sql(
                            "UPDATE citizen_profile SET birth_date_cipher=NULL,birth_date_key=NULL,birth_date_key_version=NULL")
                    .update();
        String id = verified();
        if (reason.equals("version"))
            jdbc.sql("UPDATE account SET credential_version=credential_version+1")
                    .update();
        rejected(send(
                LOOKUP,
                new FindLoginId.Command(
                        reason.equals("phone") ? "01000000001" : PHONE,
                        id,
                        reason.equals("name") ? "이모두" : NAME,
                        reason.equals("birth") ? "1994-04-12" : BIRTH)));
        rejected(find(id));
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NOT NULL"))
                .isOne();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        assertThat(
                        count(
                                "SELECT count(*) FROM account JOIN citizen_profile USING(account_id) WHERE status='ACTIVE' AND phone_key IS NOT NULL AND login_id='modu2026'"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-36 E2 가입용과 아이디 찾기용 인증은 서로 확인하거나 소비하지 않는다")
    void purposes() throws Exception {
        String other = signup.execute(PHONE).verificationId();
        String id = start.execute(PHONE).verificationId();
        rejected(find(other));
        send(CHECK, Map.of("verificationId", other))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        assertThat(signupCheck.execute(PHONE, id).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(signupCheck.execute(PHONE, other).result()).isEqualTo("VERIFIED");
        assertThat(check.execute(id, null).result()).isEqualTo("VERIFIED");
    }

    @Test
    @DisplayName("F-ACC-36 E3 문자 제한·지연 중에는 미확인이며 남은 시간 안에 재확인한다")
    void delayed() throws Exception {
        member(false);
        String id = start.execute(PHONE).verificationId();
        when(octomo.arrived(eq(PHONE), anyString())).thenReturn(false, true);
        send(CHECK, Map.of("verificationId", id))
                .andExpect(jsonPath("$.data.result").value("PENDING"));
        rejected(find(id));
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NULL AND attempt_count=0"))
                .isOne();
        assertThat(check.execute(id, null).result()).isEqualTo("VERIFIED");
        find(id).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-36 E3 개인정보 키 장애 시 소비와 감사 기록을 취소하고 같은 요청으로 복구한다")
    void unavailable() throws Exception {
        member(false);
        String id = verified();
        jdbc.sql("UPDATE citizen_profile SET birth_date_key_version=999").update();
        find(id).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NULL AND attempt_count=0"))
                .isOne();
        jdbc.sql("UPDATE citizen_profile SET birth_date_key_version=1").update();
        find(id).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-36 E2 만료된 인증은 쓸 수 없고 정리 작업을 반복해도 발신 번호와 본문은 남지 않는다")
    void expired() throws Exception {
        doReturn(Instant.now().minusSeconds(301)).when(clock).instant();
        var id = start.execute(PHONE).verificationId();
        start.execute("01000000002");
        rejected(find(id));
        rejected(send(CHECK, Map.of("verificationId", id)));
        expire.execute();
        expire.execute();
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE message_cipher IS NOT NULL"))
                .isZero();
        verifyNoInteractions(octomo);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-ACC-36 A2 기한 안에 일치하는 이름만 있는 이관 건이 있으면 첫 로그인 안내만 반환한다")
    void firstLogin(boolean expired) throws Exception {
        member(true);
        jdbc.sql(
                        "INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed) VALUES ('001',1,1,true)")
                .update();
        jdbc.sql("INSERT INTO migration_agency(tenant_id,legacy_org_id) VALUES ('001','ORG')")
                .update();
        jdbc.sql("INSERT INTO migration_scope(tenant_id,migration_id,legacy_org_id) VALUES ('001','batch','ORG')")
                .update();
        jdbc.sql(
                        "INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version) VALUES ('check','001','ORG','legacy','ref','DONE','1')")
                .update();
        jdbc.sql(
                        "INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,retention_years,retention_final_id,retention_previous_id,retention_source_version) VALUES ('src','001','SYS',repeat('c',64),3,'f1','roster','v1')")
                .update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
            SELECT 'check','src','001',phone_key,1,identity_key,1,'CLEAR',repeat('d',64) FROM citizen_profile
            """).update();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,final_result,status,account_id)
            SELECT 'request','001','batch',check_id,source_id,input_hash,'CREATED','CREATED','REGISTERED','user1' FROM migration_match
            """).update();
        jdbc.sql("UPDATE migration_agency SET retention_until=?")
                .param(java.sql.Timestamp.from(Instant.now().plusSeconds(expired ? -60 : 600)))
                .update();
        String id = verified();
        var result = send(LOOKUP, new FindLoginId.Command(PHONE, id, NAME, "1991-11-11"));
        if (expired) rejected(result);
        else
            result.andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("FIRST_LOGIN_REQUIRED"))
                    .andExpect(jsonPath("$.data.loginId").doesNotExist())
                    .andExpect(jsonPath("$.data.firstLoginProof").doesNotExist());
        rejected(find(id));
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-ACC-36 E2·R-ACC-04 절차 증빙 불일치만 다섯 번 세고 무효화한다")
    void mismatchedFlow() throws Exception {
        var id = start.execute(PHONE).verificationId();
        for (int i = 0; i < 5; i++)
            rejected(send(
                    CHECK,
                    Map.of(
                            "verificationId",
                            id,
                            "flowId",
                            java.util.UUID.randomUUID().toString())));
        assertThat(check.execute(id, null).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(
                        count(
                                "SELECT count(*) FROM phone_challenge WHERE attempt_count=5 AND message_cipher IS NULL AND invalidated_at IS NOT NULL"))
                .isOne();
        verifyNoInteractions(octomo);
    }

    @Test
    @DisplayName("F-ACC-36 E2 없는 요청과 형식 오류를 구분하고 잘못된 이름과 날짜는 인증을 소비하지 않는다")
    void invalidInput() throws Exception {
        rejected(
                send(CHECK, Map.of("verificationId", java.util.UUID.randomUUID().toString())));
        send(CHECK, Map.of("verificationId", "bad"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        member(false);
        String id = verified();
        for (var request : java.util.List.of(
                new FindLoginId.Command(PHONE, id, "\u00a0\u00a0", BIRTH),
                new FindLoginId.Command(PHONE, id, NAME, "1995-02-29")))
            send(LOOKUP, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        find(id).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-36 E2 확인한 문자도 만료 후에는 사용할 수 없다")
    void expiredAfterConfirmation() throws Exception {
        member(false);
        String id = java.util.UUID.randomUUID().toString();
        jdbc.sql("""
            INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,credential_version,
                binding_hash,created_at,verified_at,expires_at)
            SELECT ?,phone_key,1,'FIND_ID',account_id,1,?,now()-interval '5 minutes',now()-interval '1 minute',now() FROM citizen_profile
            """)
                .params(
                        id,
                        com.moduta.account.domain.AccountInputs.digest(
                                "FIND_ID/" + id + "/" + data.digest("phone", 1, PHONE)))
                .update();
        rejected(find(id));
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE used_at IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-36 E3 외부 응답 전에 재발급하면 이전 문자를 확인 처리하지 않는다")
    void replaced() {
        var challenge = start.execute(PHONE);
        when(octomo.arrived(PHONE, challenge.message())).thenAnswer(call -> {
            doReturn(challenge.resendAvailableAt()).when(clock).instant();
            start.execute(PHONE);
            return true;
        });
        assertThat(check.execute(challenge.verificationId(), null).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE verified_at IS NOT NULL"))
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-36 E3 문자 암호문 확인 장애는 실패로 세지 않고 복구 후 재확인한다")
    void retryCipher() throws Exception {
        var id = start.execute(PHONE).verificationId();
        doThrow(com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE.failure())
                .doCallRealMethod()
                .when(data)
                .open(eq("phone_challenge"), eq(id), eq("message_cipher"), any(byte[].class));
        send(CHECK, Map.of("verificationId", id))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        verifyNoInteractions(octomo);
        assertThat(count("SELECT count(*) FROM phone_challenge WHERE message_cipher IS NOT NULL AND attempt_count=0"))
                .isOne();
        assertThat(check.execute(id, null).result()).isEqualTo("VERIFIED");
    }
}
