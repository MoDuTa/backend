package com.moduta.account;

import static com.moduta.account.domain.AccountError.*;
import static com.moduta.common.core.service.ServiceModule.INTEGRATION;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.session.*;
import com.moduta.account.application.signup.*;
import com.moduta.account.domain.*;
import com.moduta.account.infra.client.*;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.*;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구. 같은 시민·두 지역 이관 건과 첫 로그인 동의를 준비한다. */
abstract class CitizenPhoneSupport {
    static final String OLD = "01000000001",
            NEW = "01000000002",
            PENDING = "01000000000",
            NAME = "김모두",
            BIRTH = "1995-04-12";
    final String password = "Test!1x" + UUID.randomUUID();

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

    void storeLegacyNumbers() {
        for (var source : List.of("001", "002")) {
            jdbc.sql("UPDATE migration_source SET legacy_member_cipher=? WHERE source_id=?")
                    .params(data.seal("migration_source", source, "legacy_member_cipher", "member"), source)
                    .update();
        }
    }

    void endSeoul() {
        storeLegacyNumbers();
        jdbc.sql("UPDATE tenant_followup SET applied_no=17,latest_no=17,ended_at=now() WHERE tenant_id='001'")
                .update();
    }

    void verifyGuidance(int version) throws Exception {
        var body = new AcceptGuidance.Command(17, "ORG", "batch", version, "1", List.of("001"));
        mvc.perform(post("/internal/account/migrations/guidance-lists")
                        .with(fromService(INTEGRATION, new TenantId("001")).idempotencyKey("list-" + version))
                        .header("X-Request-ID", "0193d4e7-1da0-7fa4-a501-f4c7b1632976")
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(true));
    }

    String phone(String number) {
        return data.digest("phone", 1, number);
    }

    void citizen(String id, String number) {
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

    String proof(String id, String purpose) {
        return reauth.execute(
                        new CurrentUser(id, UserRole.CITIZEN, null, id + "-session", 1L, null, null, null),
                        new ReauthenticateCitizen.Command(purpose, password, null))
                .reauthProof();
    }

    int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    ResultActions request(String path, Object body) throws Exception {
        var headers = fromGateway();
        if (path.startsWith("/me/"))
            headers.user(UserRole.CITIZEN, "alice")
                    .header("X-Session-ID", "alice-session")
                    .header("X-Session-Version", "1");
        return mvc.perform(
                post(path).with(headers).contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    CompleteFirstLogin.Command approved() {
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

    ResultActions send(String id, String key, ChangeCitizenPhone.Command body) throws Exception {
        return send(id, id + "-session", 1L, key, body);
    }

    ResultActions send(String id, String session, long version, String key, ChangeCitizenPhone.Command body)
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
}
