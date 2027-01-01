package com.moduta.account;

import static com.moduta.account.domain.AccountError.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.session.LoginCitizen;
import com.moduta.account.application.signup.*;
import com.moduta.account.domain.AccountInputs;
import com.moduta.account.domain.PersonalData;
import com.moduta.account.infra.client.*;
import com.moduta.account.infra.migration.MigrationFiles;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.*;
import com.moduta.common.core.idempotency.*;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.Callable;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-30 이관 회원 첫 로그인 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
@Sql("/sql/migration/registrations.sql")
class FirstLoginIntegrationTest {
    static final String PHONE = "01000000000", NAME = "김모두", BIRTH = "1995-04-12", BASE = "/account/first-logins/";
    private final String password = "Test!1x" + UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @MockitoSpyBean
    DataSource source;

    @Autowired
    JsonMapper json;

    @MockitoSpyBean
    PersonalData data;

    @Autowired
    StartFirstLogin start;

    @Autowired
    CheckLookupPhone check;

    @Autowired
    StartPhoneChallenge signupStart;

    @Autowired
    PhoneVerification signupCheck;

    @Autowired
    SignupCitizen signup;

    @Autowired
    VerifyFirstLogin verify;

    @Autowired
    SubmitFirstLoginConsent consent;

    @Autowired
    CompleteFirstLogin complete;

    @Autowired
    CloseMigration close;

    @Autowired
    LoginCitizen login;

    @MockitoSpyBean
    Clock clock;

    @MockitoBean
    OctomoClient octomo;

    @MockitoBean
    PolicyClient policy;

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        CitizenSignupIntegrationTest.keys(registry);
        for (String purpose : List.of("identity", "birth-date")) {
            byte[] key = new byte[32];
            new java.security.SecureRandom().nextBytes(key);
            registry.add(
                    "moduta.account.protection." + purpose + ".keys.2",
                    () -> Base64.getEncoder().encodeToString(key));
        }
    }

    @BeforeEach
    void setup() {
        when(octomo.arrived(eq(PHONE), anyString())).thenReturn(true);
        when(policy.record(any())).thenAnswer(i -> recorded(i.getArgument(0)));
        for (String tenant : List.of("001", "002"))
            doReturn("c".repeat(64)).when(data).digest("migration", 1, "SOURCE", tenant, "SYS", "0001");
        prepareIdentity();
    }

    private void prepareIdentity() {
        var phone = data.digest("phone", 1, PHONE);
        var name = data.digest("identity", 1, "PHONE_NAME", PHONE, NAME);
        jdbc.sql("UPDATE citizen_profile SET phone_key=?,phone_cipher=?,identity_key=?")
                .params(phone, data.seal("citizen_profile", "pending", "phone_cipher", PHONE), name)
                .update();
        jdbc.sql("UPDATE migration_match SET phone_key=?,identity_key=?")
                .params(phone, name)
                .update();
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 day' WHERE tenant_id='001'")
                .update();
    }

    private ApiResponse<PolicyClient.Recorded> recorded(PolicyClient.Request r) {
        return ApiResponse.of(new PolicyClient.Recorded(r.signupRequestId(), r.accountId(), "RECORDED", Instant.now()));
    }

    private ResultActions send(String suffix, Object input) throws Exception {
        return mvc.perform(post(BASE + suffix)
                .with(fromGateway())
                .contentType("application/json")
                .content(json.writeValueAsBytes(input)));
    }

    private int count(String sql) {
        return jdbc.sql("SELECT count(*) FROM " + sql).query(Integer.class).single();
    }

    private VerifyFirstLogin.Command command(String id) {
        return new VerifyFirstLogin.Command(PHONE, id, "김 모 두", BIRTH);
    }

    private VerifyFirstLogin.Result verified() {
        return verify.execute(command(start.execute(PHONE).verificationId()));
    }

    private SignupCitizen.Consent choices(String type, String flow, String list) {
        return new SignupCitizen.Consent(
                type, flow, list, List.of(new PolicyClient.Choice("v1", "TERMS_OF_SERVICE", true)));
    }

    private SubmitFirstLoginConsent.Command submit(VerifyFirstLogin.Result r) {
        return new SubmitFirstLoginConsent.Command(r.firstLoginProof(), choices("FIRST_LOGIN", r.flowId(), "list"));
    }

    private CompleteFirstLogin.Command finish(String token) {
        return new CompleteFirstLogin.Command(token, "Move001", password);
    }

    private CompleteFirstLogin.Command approved() {
        var result = verified();
        assertThat(result.nextStep()).isEqualTo("CONSENT");
        assertThat(consent.execute(submit(result)).result()).isEqualTo("APPROVED");
        return finish(result.firstLoginProof());
    }

    private void refuse(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, ErrorCode code) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private CloseMigration.Reply revoke() {
        return close.execute(
                        "001",
                        new CloseMigration.Command(
                                "ORG",
                                "batch",
                                List.of(new CloseMigration.Member("001", "SYS", "0001", null, "POST_OPEN_REVOKED"))))
                .members()
                .getFirst();
    }

    @Test
    @DisplayName("F-ACC-30 기본·P1 API-ACC-16~19·81 직접 인증 후 개시 전 일치 지역에도 완료를 통지하고 로그인은 별도로 한다")
    void direct() throws Exception {
        var response = send("challenges", Map.of("phone", PHONE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.message").isString())
                .andExpect(jsonPath("$.data.userId").doesNotExist())
                .andReturn();
        var id = json.readTree(response.getResponse().getContentAsByteArray())
                .at("/data/verificationId")
                .asString();
        mvc.perform(post("/account/phone-verifications/checks")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(Map.of("verificationId", id))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("VERIFIED"));
        var checked = send("verifications", command(id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nextStep").value("CONSENT"))
                .andReturn();
        var proof = json.readTree(checked.getResponse().getContentAsByteArray()).path("data");
        var token = proof.path("firstLoginProof").asString();
        assertThat(count("citizen_profile WHERE birth_date_cipher IS NOT NULL")).isZero();
        send(
                        "consents",
                        new SubmitFirstLoginConsent.Command(
                                token,
                                choices("FIRST_LOGIN", proof.path("flowId").asString(), "list")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("APPROVED"));
        send("completions", finish(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("COMPLETED"))
                .andExpect(jsonPath("$.data.recoveryCode").isString())
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                .andExpect(jsonPath("$.data.userId").doesNotExist());
        assertThat(count("signup_proof WHERE pending_cipher IS NOT NULL")).isZero();
        assertThat(count("login_session")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-06'")).isOne();
        assertThat(count("""
            migration_request r JOIN account a USING(account_id) JOIN outbox_event o ON o.event_id=r.first_login_event_id
            WHERE a.account_id='pending' AND a.status='ACTIVE' AND a.joined_at=r.first_login_completed_at
              AND o.event_type='EV-ACC-12' AND o.tenant_id=r.tenant_id AND (o.payload->>'completedAt')::timestamptz=a.joined_at
              AND o.payload->'accountRequestIds'=jsonb_build_array(r.request_id)
            """)).isEqualTo(2);
        assertThat(login.execute(new LoginCitizen.Command("move001", password, false))
                        .result())
                .isEqualTo("LOGGED_IN");
    }

    @Test
    @DisplayName("F-ACC-30 A2 동시 완료에서 한 번만 복구 코드를 주고 자격과 지역별 통지를 바꾸지 않는다")
    void race() {
        var cmd = approved();
        var results = ConcurrentCalls.twice(() -> complete.execute(cmd));
        assertThat(results).allMatch(x -> x.error() == null);
        assertThat(results)
                .extracting(x -> x.value().result())
                .containsExactlyInAnyOrder("COMPLETED", "ALREADY_ACTIVE");
        assertThat(results).filteredOn(x -> x.value().recoveryCode() != null).hasSize(1);
        assertThat(complete.execute(new CompleteFirstLogin.Command(cmd.firstLoginProof(), "other01", "Other!2026"))
                        .recoveryCode())
                .isNull();
        assertThat(count("account WHERE login_id='move001'")).isOne();
        assertThat(count("recovery_code")).isOne();
        assertThat(jdbc.sql("""
            SELECT payload->>'action' FROM outbox_event
            WHERE event_type='EV-ACC-06' AND payload->>'targetAccountId'='pending'
            """).query(String.class).list()).containsExactly("FIRST_LOGIN_COMPLETED");
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12'")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-30 E1 API-ACC-93 철회가 먼저 확정되면 개시 전 일치 건만으로 전환하지 않는다")
    void revoked() {
        var cmd = approved();
        assertThat(revoke().closeType()).isEqualTo("LINK_CLOSED");
        refuse(() -> complete.execute(cmd), ACC_FIRST_LOGIN_UNAVAILABLE);
        assertThat(count("outbox_event WHERE event_type IN ('EV-ACC-12','EV-ACC-13')"))
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-30 E1·E3 마지막 건 파기 후 서명된 확인값과 변조된 확인값을 구분한다")
    void purged() {
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '4 years' WHERE tenant_id='002'")
                .update();
        var cmd = approved();
        close.execute(
                "002",
                new CloseMigration.Command(
                        "ORG",
                        "batch",
                        List.of(new CloseMigration.Member("002", "SYS", "0001", null, "RETENTION_EXPIRED"))));
        assertThat(revoke().closeType()).isEqualTo("ACCOUNT_PURGED");
        assertThat(count("signup_proof")).isZero();
        refuse(() -> complete.execute(cmd), ACC_FIRST_LOGIN_UNAVAILABLE);
        var token = cmd.firstLoginProof();
        refuse(
                () -> complete.execute(
                        finish(token.substring(0, token.length() - 1) + (token.endsWith("1") ? "2" : "1"))),
                ACC_FIRST_LOGIN_PROOF_INVALID);
    }

    @Test
    @DisplayName("F-ACC-30 D-ACC-79 철회와 완료가 겹쳐도 먼저 확정한 한쪽만 성공한다")
    void revokeRace() {
        var cmd = approved();
        var outcomes = ConcurrentCalls.together(
                () -> {
                    try {
                        return complete.execute(cmd).result();
                    } catch (BusinessException e) {
                        assertThat(e.getErrorCode()).isEqualTo(ACC_FIRST_LOGIN_UNAVAILABLE);
                        return "UNAVAILABLE";
                    }
                },
                () -> {
                    var r = revoke();
                    return r.reason() == null ? r.closeType() : r.reason();
                });
        assertThat(outcomes).allMatch(x -> x.error() == null);
        var active = count("account WHERE status='ACTIVE'") == 1;
        assertThat(outcomes)
                .extracting(ConcurrentCalls.Outcome::value)
                .containsExactlyInAnyOrder(
                        active ? "COMPLETED" : "UNAVAILABLE", active ? "NOT_FIRST_LOGIN_PENDING" : "LINK_CLOSED");
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12'")).isEqualTo(active ? 2 : 0);
    }

    @Test
    @DisplayName("F-ACC-30 E2·E3·E8 문자 미도착·장애는 소비하지 않고 본인 불일치만 한 번 소비한다")
    void challenge() throws Exception {
        var id = start.execute(PHONE).verificationId();
        send("challenges", Map.of("phone", PHONE))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        doReturn(false, false, true).when(octomo).arrived(eq(PHONE), anyString());
        assertThat(check.execute(id, null).result()).isEqualTo("PENDING");
        assertThat(verify.execute(command(id)).result()).isEqualTo("PENDING");
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL OR attempt_count>0"))
                .isZero();
        refuse(
                () -> verify.execute(new VerifyFirstLogin.Command(PHONE, id, "다른이름", BIRTH)),
                ACC_FIRST_LOGIN_IDENTITY_MISMATCH);
        assertThat(verify.execute(command(id)).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(count("signup_proof")).isZero();
        assertThat(count("migration_request WHERE hold_reason IS NOT NULL")).isZero();
    }

    @Test
    @DisplayName("F-ACC-30 E1·E3 발급 시 대상은 숨기고 가입 인증과 첫 로그인 인증을 섞지 않는다")
    void unrelated() {
        String other = "01000000001";
        when(octomo.arrived(eq(other), anyString())).thenReturn(true);
        var id = start.execute(other).verificationId();
        refuse(() -> verify.execute(new VerifyFirstLogin.Command(other, id, NAME, BIRTH)), ACC_FIRST_LOGIN_UNAVAILABLE);
        var phoneId = signupStart.execute(PHONE).verificationId();
        refuse(() -> verify.execute(command(phoneId)), ACC_INVALID_REQUEST);
        assertThat(signupCheck.execute(PHONE, phoneId).result()).isEqualTo("VERIFIED");
        var first = start.execute(PHONE).verificationId();
        assertThat(signupCheck.execute(PHONE, first).result()).isEqualTo("CODE_UNUSABLE");
        var expired = UUID.randomUUID().toString();
        jdbc.sql("""
            INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,credential_version,
                binding_hash,created_at,verified_at,expires_at)
            SELECT ?,phone_key,1,'FIRST_LOGIN',account_id,1,?,now()-interval '5 minutes',now()-interval '1 minute',now() FROM citizen_profile
            """)
                .params(
                        expired,
                        com.moduta.account.domain.AccountInputs.digest(
                                "FIRST_LOGIN/" + expired + "/" + data.digest("phone", 1, PHONE)))
                .update();
        assertThat(verify.execute(command(expired)).result()).isEqualTo("CODE_UNUSABLE");
    }

    @Test
    @DisplayName("F-ACC-30 E10 개시한 지역은 불일치하고 일치한 지역은 개시 전이면 확인값을 주지 않는다")
    void unopened() {
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE tenant_id='001'")
                .update();
        refuse(this::verified, ACC_SERVICE_NOT_OPENED);
        assertThat(count("signup_proof")).isZero();
    }

    @Test
    @DisplayName("F-ACC-30 E3 확인값 만료 시 임시 이름·생년월일을 파기하고 승인 결과는 유지한다")
    void expired(@Autowired ExpireLookupChallenges cleanup) {
        var cmd = approved();
        jdbc.sql("UPDATE signup_proof SET expires_at=clock_timestamp()").update();
        refuse(() -> complete.execute(cmd), ACC_FIRST_LOGIN_PROOF_INVALID);
        cleanup.execute();
        assertThat(count("signup_proof WHERE pending_cipher IS NOT NULL")).isZero();
        assertThat(count("first_login_application WHERE status='APPROVED'")).isOne();
        var next = signupTransition();
        assertThat(next.nextStep()).isEqualTo("COMPLETION");
        assertThat(complete.execute(finish(next.firstLoginProof())).result()).isEqualTo("COMPLETED");
    }

    private SignupCitizen.Command signupRequest(String birth) {
        var phone = signupCheck.execute(PHONE, signupStart.execute(PHONE).verificationId());
        return new SignupCitizen.Command(
                phone.signupProof(),
                PHONE,
                "unused01",
                "Unused!2026",
                NAME,
                birth,
                choices("PHONE", phone.flowId(), "phone-list"));
    }

    @Test
    @DisplayName("F-ACC-01 A5~A7 개시 지역에 일치 건이 없으면 일반 가입은 공통 안내만 주고 가입 증표를 폐기한다")
    void rejectedTransition() {
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE tenant_id='001'")
                .update();
        var request = signupRequest(BIRTH);
        refuse(() -> signup.execute(request), ACC_PHONE_UNAVAILABLE);
        refuse(() -> signup.execute(request), ACC_SIGNUP_PROOF_INVALID);
        assertThat(count("signup_proof WHERE proof_type='FIRST_LOGIN'")).isZero();
        verifyNoInteractions(policy);
    }

    @Test
    @DisplayName("F-ACC-30 D-ACC-80 만료된 다른 지역은 닫고 유효한 지역만 완료한다")
    void expiredOtherRegion() {
        var cmd = approved();
        jdbc.sql(
                        "UPDATE tenant_followup SET service_opened_at=clock_timestamp()-interval '3 years' WHERE tenant_id='002'")
                .update();
        assertThat(complete.execute(cmd).result()).isEqualTo("COMPLETED");
        assertThat(
                        count(
                                "migration_request WHERE tenant_id='002' AND close_reason='RETENTION_EXPIRED' AND first_login_event_id IS NULL"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12'")).isOne();
    }

    private SignupCitizen.Result signupTransition() {
        var request = signupRequest(BIRTH);
        var r = signup.execute(request);
        assertThat(r.result()).isEqualTo("FIRST_LOGIN_REQUIRED");
        assertThat(r.signupRequestId()).isNull();
        assertThat(r.userId()).isNull();
        refuse(() -> signup.execute(request), ACC_SIGNUP_PROOF_INVALID);
        return r;
    }

    @Test
    @DisplayName("F-ACC-01 A4·F-ACC-30 가입 전환 시 일반 동의와 아이디·비밀번호를 버리고 새 절차를 시작한다")
    void transition() {
        var r = signupTransition();
        assertThat(r.nextStep()).isEqualTo("CONSENT");
        assertThat(count("account WHERE login_id IS NOT NULL OR password_hash IS NOT NULL"))
                .isZero();
        verifyNoInteractions(policy);
        var first = new SubmitFirstLoginConsent.Command(
                r.firstLoginProof(), choices("FIRST_LOGIN", r.flowId(), "new-list"));
        consent.execute(first);
        assertThat(complete.execute(finish(r.firstLoginProof())).result()).isEqualTo("COMPLETED");
        verify(policy)
                .record(argThat(x ->
                        x.flowType().equals("FIRST_LOGIN") && x.presentationId().equals("new-list")));
        assertThat(count("account WHERE login_id='move001'")).isOne();
    }

    @Test
    @DisplayName("F-ACC-30 A1·E5 응답 유실 뒤 가입 전환은 처음 신청을 복원하고 변경된 선택을 거절한다")
    void resume() {
        var first = verified();
        var requests = new ArrayList<PolicyClient.Request>();
        doAnswer(i -> {
                    PolicyClient.Request request = i.getArgument(0);
                    requests.add(request);
                    if (requests.size() == 1) throw RemoteCallException.noResponse("policy", new java.io.IOException());
                    return recorded(request);
                })
                .when(policy)
                .record(any());
        assertThat(consent.execute(submit(first)).result()).isEqualTo("PENDING");
        refuse(() -> complete.execute(finish(first.firstLoginProof())), ACC_CONSENT_NOT_APPROVED);
        var next = signupTransition();
        assertThat(next.flowId()).isEqualTo(first.flowId());
        assertThat(next.nextStep()).isEqualTo("CONSENT_RETRY");
        refuse(() -> consent.execute(submit(first)), ACC_FIRST_LOGIN_PROOF_INVALID);
        refuse(
                () -> consent.execute(new SubmitFirstLoginConsent.Command(
                        next.firstLoginProof(), choices("FIRST_LOGIN", next.flowId(), "changed"))),
                ACC_CONSENT_INPUT_CONFLICT);
        assertThat(consent.execute(new SubmitFirstLoginConsent.Command(next.firstLoginProof(), null))
                        .result())
                .isEqualTo("APPROVED");
        assertThat(requests).hasSize(2);
        assertThat(requests.getLast()).isEqualTo(requests.getFirst());
        assertThat(count("first_login_application")).isOne();
    }

    @Test
    @DisplayName("F-ACC-30 E4·E6 새 목록 없이 접수하지 않고 최종 거절은 동의만 정리한다")
    void rejection() {
        var r = verified();
        refuse(
                () -> consent.execute(new SubmitFirstLoginConsent.Command(r.firstLoginProof(), null)),
                ACC_INVALID_REQUEST);
        verifyNoInteractions(policy);
        doThrow(RemoteCallException.error("policy", 409, "POL_PRESENTATION_EXPIRED"))
                .doAnswer(i -> recorded(i.getArgument(0)))
                .when(policy)
                .record(any());
        refuse(() -> consent.execute(submit(r)), ACC_CONSENT_REJECTED);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-01' AND payload->>'userId'='pending'"))
                .isOne();
        assertThat(count("account WHERE status='FIRST_LOGIN'")).isOne();
        assertThat(consent.execute(new SubmitFirstLoginConsent.Command(
                                r.firstLoginProof(), choices("FIRST_LOGIN", r.flowId(), "new")))
                        .result())
                .isEqualTo("APPROVED");
        assertThat(count("first_login_application WHERE status='REJECTED'")).isOne();
    }

    @Test
    @DisplayName("F-ACC-30 E7·E9 잘못된 입력과 아이디 중복은 승인·확인값을 유지한다")
    void taken() {
        var cmd = approved();
        refuse(
                () -> complete.execute(new CompleteFirstLogin.Command(cmd.firstLoginProof(), null, null)),
                ACC_INVALID_REQUEST);
        jdbc.sql(
                        "INSERT INTO account(account_id,role_code,status,login_id,password_hash) VALUES ('other','CITIZEN','ACTIVE','move001','$argon2id$v=19$fixture')")
                .update();
        refuse(() -> complete.execute(cmd), ACC_LOGIN_ID_TAKEN);
        assertThat(count("first_login_application WHERE status='APPROVED'")).isOne();
        assertThat(count("outbox_event WHERE event_type IN ('EV-ACC-12','EV-ACC-13')"))
                .isZero();
        assertThat(complete.execute(new CompleteFirstLogin.Command(cmd.firstLoginProof(), "free001", password))
                        .result())
                .isEqualTo("COMPLETED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"NAME_MISMATCH", "BIRTH_DATE_MISMATCH"})
    @DisplayName("F-ACC-30 D-ACC-84 부분 불일치는 이름 우선으로 구분해 해당 지역에만 EV-ACC-13을 발행한다")
    void partial(String reason) {
        jdbc.sql(
                        "UPDATE migration_match SET birth_date_key=repeat('f',64),birth_date_key_version=1 WHERE tenant_id='002'")
                .update();
        if (reason.equals("NAME_MISMATCH"))
            jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE tenant_id='002'")
                    .update();
        var cmd = approved();
        assertThat(count("migration_request WHERE hold_reason IS NOT NULL")).isZero();
        complete.execute(cmd);
        assertThat(
                        count(
                                "migration_request WHERE tenant_id='002' AND first_result='LINKED' AND hold_reason IS NOT NULL AND first_login_event_id IS NULL"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12' AND tenant_id='001'"))
                .isOne();
        assertThat(jdbc.sql(
                                "SELECT payload->>'holdReason' FROM outbox_event WHERE event_type='EV-ACC-13' AND tenant_id='002' AND payload->>'changeType'='HELD'")
                        .query(String.class)
                        .single())
                .isEqualTo(reason);
    }

    @Test
    @DisplayName("F-ACC-30 D-ACC-80 확정 직전 개시 지역의 3년 만료 정각이 오면 만료 건만 닫고 보류도 만들지 않는다")
    void deadline() {
        // 달력 기준 만료 직전과 정각은 동일한 DB 시각으로 비교한다.
        assertThat(jdbc.sql("""
            SELECT migration_link_allowed(opened,3,deadline-interval '1 microsecond')
              AND NOT migration_link_allowed(opened,3,deadline)
            FROM (SELECT service_opened_at AS opened,migration_deadline(service_opened_at,3) AS deadline
              FROM tenant_followup WHERE tenant_id='001') boundary
            """).query(Boolean.class).single()).isTrue();
        var cmd = approved();
        jdbc.sql(
                        "UPDATE tenant_followup SET service_opened_at=clock_timestamp()-interval '3 years' WHERE tenant_id='001'")
                .update();
        refuse(() -> complete.execute(cmd), ACC_FIRST_LOGIN_UNAVAILABLE);
        assertThat(
                        count(
                                "migration_request WHERE tenant_id='001' AND close_reason='RETENTION_EXPIRED' AND first_login_event_id IS NULL"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type IN ('EV-ACC-12','EV-ACC-13')"))
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-30·F-ACC-01 미래 생년월일은 가입 증표·첫 로그인 문자를 소비하지 않는다")
    void future() {
        var request = signupRequest("2999-01-01");
        refuse(() -> signup.execute(request), ACC_INVALID_REQUEST);
        assertThat(count("signup_proof WHERE status='ISSUED'")).isOne();
        var id = start.execute(PHONE).verificationId();
        refuse(() -> verify.execute(new VerifyFirstLogin.Command(PHONE, id, NAME, "2999-01-01")), ACC_INVALID_REQUEST);
        assertThat(verify.execute(command(id)).nextStep()).isEqualTo("CONSENT");
    }

    @Test
    @DisplayName("F-ACC-30 E7 저장 장애 시 프로필·완료·이벤트를 롤백하고 같은 승인으로 재시도한다")
    void failedWrite() throws Exception {
        var cmd = approved();
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("fixture"))
                .doCallRealMethod()
                .when(data)
                .randomToken(24);
        send("completions", cmd)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        assertThat(count("account WHERE status='FIRST_LOGIN' AND login_id IS NULL"))
                .isOne();
        assertThat(count("citizen_profile WHERE birth_date_cipher IS NOT NULL")).isZero();
        assertThat(count("first_login_application WHERE status='APPROVED'")).isOne();
        assertThat(count("migration_request WHERE first_login_event_id IS NOT NULL"))
                .isZero();
        assertThat(count("outbox_event")).isZero();
        assertThat(complete.execute(cmd).result()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("F-ACC-29 E10 D-ACC-84 기존 소유자의 정정판만 해제하고 중복 통지와 첫 로그인 소급을 막는다")
    void releasePartialHold(
            @Autowired RegisterMigration register,
            @Autowired PrecheckMigration precheck,
            @Autowired ConfigurableEnvironment environment,
            @org.junit.jupiter.api.io.TempDir Path root)
            throws Exception {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=?")
                .param(AccountInputs.digest("fixture"))
                .update();
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE tenant_id='002'")
                .update();
        complete.execute(approved());
        var held = recheck(register, "002");
        assertThat(held.reason()).isEqualTo("NAME_MISMATCH");
        var properties = environment.getPropertySources();
        properties.addFirst(new MapPropertySource(
                "release-test",
                Map.of(
                        "moduta.account.migration.intake-enabled",
                        true,
                        "moduta.account.migration.root",
                        root.toString(),
                        "moduta.account.migration.bucket",
                        "test")));
        try {
            String path = "002/account/members/ORG/v2/B1/";
            String prefix = "s3://test/" + path;
            String record = "records/" + UUID.randomUUID() + ".json";
            var dir = root.resolve(path);
            Files.createDirectories(dir.resolve("records"));
            var body = json.writeValueAsString(new MigrationFiles.Member("SYS", "0001", null, PHONE, NAME, BIRTH));
            Files.writeString(dir.resolve(record), body);
            var entry = new MigrationFiles.Entry("SYS", "0001", null, prefix + record, AccountInputs.digest(body));
            Files.writeString(
                    dir.resolve("manifest.json"),
                    json.writeValueAsString(new MigrationFiles.Manifest("ORG", "v2", List.of("SYS"), List.of(entry))));
            var time = Instant.now();
            precheck.execute(
                    "002",
                    new PrecheckMigration.Command(
                            "ORG", "legacy", "002", time, "v2", "batch", List.of("SYS"), prefix + "manifest.json"));
            java.util.function.BiFunction<String, String, RegisterMigration.Outcome> submit = (id, prior) -> {
                var key = IdempotencyKey.of(
                        UUID.randomUUID().toString(),
                        new RequestActor(RequestActor.Type.SERVICE, "002.integration"),
                        new TenantId("002"),
                        Map.of());
                return register.execute(
                                key,
                                new RegisterMigration.Command(
                                        "ORG",
                                        "legacy",
                                        "002",
                                        time,
                                        "v2",
                                        "batch",
                                        List.of(new RegisterMigration.Member(
                                                id, "SYS", "0001", null, prefix + record, prior))))
                        .outcomes()
                        .getFirst();
            };
            assertThat(submit.apply("wrong", "001").reason()).isEqualTo("REQUEST_CHANGED");
            assertThat(recheck(register, "002")).isEqualTo(held);
            for (var released : ConcurrentCalls.twice(() -> submit.apply("new", "002"))) {
                assertThat(released.error()).isNull();
                assertThat(released.value().result()).isEqualTo("LINKED");
                assertThat(released.value().userId()).isEqualTo("pending");
                assertThat(released.value().firstRequestId()).isEqualTo("002");
                assertThat(released.value().firstLoginCompletedAt()).isNull();
            }
            Files.delete(dir.resolve(record));
            var original = recheck(register, "002");
            assertThat(submit.apply("new", "002")).isEqualTo(original);
            assertThat(submit.apply("alias", "002")).isEqualTo(original);
            assertThat(
                            count(
                                    "outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-13' AND payload->>'changeType'='RELEASED' AND payload->>'holdReason'='NAME_MISMATCH'"))
                    .isOne();
            assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                    .isZero();
        } finally {
            properties.remove("release-test");
        }
    }

    @Test
    @DisplayName("F-ACC-30 API-ACC-62 종전 등록 재확인은 최초 결과와 첫 로그인 대기·완료·보류를 구분한다")
    void lookup(@Autowired RegisterMigration register) {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=?")
                .param(com.moduta.account.domain.AccountInputs.digest("fixture"))
                .update();
        jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE tenant_id='002'")
                .update();
        var cmd = approved();
        var before = recheck(register, "001");
        assertThat(before.result()).isEqualTo("CREATED");
        assertThat(before.isFirstLoginPending()).isTrue();
        assertThat(before.firstLoginCompletedAt()).isNull();
        complete.execute(cmd);
        var after = recheck(register, "001");
        assertThat(after.result()).isEqualTo("CREATED");
        assertThat(after.isFirstLoginPending()).isFalse();
        assertThat(after.firstLoginCompletedAt()).isNotNull();
        var held = recheck(register, "002");
        assertThat(held.result()).isEqualTo("HELD");
        assertThat(held.reason()).isEqualTo("NAME_MISMATCH");
        assertThat(held.firstRequestId()).isEqualTo("002");
        assertThat(held.userId()).isNull();
        assertThat(held.firstAcceptedAt()).isNull();
        assertThat(held.firstLoginCompletedAt()).isNull();
        assertThat(held.isFirstLoginPending()).isNull();
        assertThat(recheck(register, "002")).isEqualTo(held);
        assertThat(
                        count(
                                "migration_request WHERE tenant_id='002' AND first_result='LINKED' AND account_id IS NOT NULL AND hold_reason='NAME_MISMATCH'"))
                .isOne();
        assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-13'"))
                .isOne();
        assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                .isZero();
    }

    private ApplyMigrationRetention.Command lateEvidence(boolean empty) {
        var period = prepareDaejeonRetention();
        jdbc.sql("UPDATE migration_check SET migration_id='batch' WHERE check_id='002'")
                .update();
        if (empty) {
            return new ApplyMigrationRetention.Command(
                    "ORG",
                    "batch",
                    "1",
                    "batch",
                    "R",
                    period.members(),
                    new ApplyMigrationRetention.EmptyRosterEvidence(
                            "002", "ORG", "R", "v0", 0, "2026-12-15T09:00:00+09:00", "batch"));
        }
        jdbc.sql("""
            INSERT INTO migration_scope(tenant_id,legacy_org_id,migration_id)
                VALUES ('002','ORG','B'),('002','ORG','f1')
            """).update();
        jdbc.sql("""
            INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version,migration_id)
                VALUES ('B','002','ORG','legacy','B','DONE','vB','B')
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,
                identity_key,identity_key_version,result,input_hash)
            SELECT 'B',source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash
            FROM migration_match WHERE check_id='002'
            """).update();
        var history = List.of(
                new ApplyMigrationRetention.Correction("batch", null, "1", true, null),
                new ApplyMigrationRetention.Correction("B", "batch", "vB", true, "ref-B"));
        return new ApplyMigrationRetention.Command(
                "ORG",
                "batch",
                "v1",
                "f1",
                "B",
                List.of(new ApplyMigrationRetention.Member("002", "SYS", "0001", null, 1, history)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMPTY", "CORRECTED", "EMPTY_EXPIRED", "CORRECTED_MISMATCH"})
    @DisplayName("F-ACC-29 P5·F-ACC-30 지연된 빈 명단·마감 정정의 최초 기간도 원천별 완료·만료·보류 조건을 지킨다")
    void lateInitialEvidence(
            String scenario,
            @Value("${spring.flyway.url}") String url,
            @Value("${spring.flyway.password}") String flywayPassword,
            @Autowired RegisterMigration register,
            @Autowired ApplyMigrationRetention retention,
            @Autowired TransactionTemplate tx)
            throws Exception {
        FirstLoginUpgradeTest.withRegistrations(url, flywayPassword, config -> {
            config.target("latest").load().migrate();
            doAnswer(call -> config.getDataSource().getConnection())
                    .when(source)
                    .getConnection();
            try {
                boolean empty = scenario.startsWith("EMPTY");
                var c = lateEvidence(empty);
                complete.execute(approved());
                var seoul = recheck(register, "001");
                var pending = recheck(register, "002");
                assertThat(pending.isFirstLoginPending()).isTrue();
                var without = new ApplyMigrationRetention.Command(
                        "ORG",
                        "batch",
                        c.sourceVersion(),
                        c.finalId(),
                        c.previousId(),
                        List.of(new ApplyMigrationRetention.Member("002", "SYS", "0001", null, 1)));
                assertThat(retention
                                .execute("002", without)
                                .members()
                                .getFirst()
                                .reason())
                        .isEqualTo(empty ? "VERSION_NOT_READY" : "PREVIOUS_MISMATCH");
                assertThat(jdbc.sql("""
                    SELECT decision FROM late_retention_decision('002','002',?,?,?,1,clock_timestamp())
                    """)
                                .params(c.finalId(), c.previousId(), c.sourceVersion())
                                .query(String.class)
                                .list())
                        .doesNotContain("MATCH", "EXPIRED");
                if (scenario.endsWith("EXPIRED"))
                    jdbc.sql(
                                    "UPDATE tenant_followup SET service_opened_at=clock_timestamp()-interval '1 year' WHERE tenant_id='002'")
                            .update();
                if (scenario.endsWith("MISMATCH"))
                    jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE check_id='002'")
                            .update();
                tx.executeWithoutResult(status -> {
                    assertThat(retention.execute("002", c).members().getFirst().result())
                            .isEqualTo("APPLIED");
                    assertThat(jdbc.sql("SELECT current_setting('moduta.retention_evidence',true)")
                                    .query(String.class)
                                    .single())
                            .isEmpty();
                    status.setRollbackOnly();
                });
                assertThat(recheck(register, "002")).isEqualTo(pending);
                assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                        .isZero();
                if (scenario.equals("CORRECTED")) {
                    jdbc.sql("""
                        INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
                        VALUES ('dup','002','batch','002','002',?,'LINKED')
                        """).param(AccountInputs.digest("fixture")).update();
                    var alias = new ApplyMigrationRetention.Member(
                            "dup",
                            "SYS",
                            "0001",
                            null,
                            1,
                            c.members().getFirst().correctionHistory());
                    var duplicate = new ApplyMigrationRetention.Command(
                            "ORG", "batch", c.sourceVersion(), c.finalId(), c.previousId(), List.of(alias));
                    var reply = retention.execute("002", duplicate).members().getFirst();
                    assertThat(reply.accountRequestId()).isEqualTo("dup");
                    assertThat(reply.result()).isEqualTo("APPLIED");
                    assertThat(count("""
                        outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'
                          AND payload->'accountRequestIds'=jsonb_build_array('002'::text)
                        """)).isOne();
                } else {
                    assertThat(retention.execute("002", c).members().getFirst().result())
                            .isEqualTo("APPLIED");
                }
                assertThat(retention.execute("002", c).members().getFirst().result())
                        .isEqualTo("UNCHANGED");
                assertThat(recheck(register, "001")).isEqualTo(seoul);
                var result = recheck(register, "002");
                assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-13'"))
                        .isZero();
                if (scenario.endsWith("EXPIRED")) {
                    assertThat(result.reason()).isEqualTo("MIGRATION_CLOSED");
                    assertThat(count("migration_match WHERE tenant_id='002'")).isZero();
                    assertThat(count("account WHERE account_id='pending' AND status='ACTIVE'"))
                            .isOne();
                } else if (scenario.endsWith("MISMATCH")) {
                    assertThat(result.reason()).isEqualTo("NAME_MISMATCH");
                } else {
                    assertThat(result.firstLoginCompletedAt()).isAfter(seoul.firstLoginCompletedAt());
                    assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                            .isOne();
                    return;
                }
                assertThat(result.firstLoginCompletedAt()).isNull();
                assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                        .isZero();
            } finally {
                doCallRealMethod().when(source).getConnection();
            }
        });
    }

    private ApplyMigrationRetention.Command prepareDaejeonRetention() {
        prepareIdentity();
        jdbc.sql("UPDATE migration_match SET member_ref_hash=?")
                .param(com.moduta.account.domain.AccountInputs.digest("fixture"))
                .update();
        jdbc.sql("""
            UPDATE migration_source SET retention_years=1,retention_final_id='f1',
                retention_previous_id='batch',retention_source_version='v1' WHERE tenant_id='001'
            """).update();
        jdbc.sql("""
            INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version,migration_id)
            VALUES ('final','002','ORG','legacy','final','DONE','v1','f1')
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,
                identity_key,identity_key_version,result,input_hash)
            SELECT 'final',source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash
            FROM migration_match WHERE tenant_id='002'
            """).update();
        return new ApplyMigrationRetention.Command(
                "ORG",
                "batch",
                "v1",
                "f1",
                "batch",
                List.of(new ApplyMigrationRetention.Member("002", "SYS", "0001", null, 1)));
    }

    @ParameterizedTest(name = "대전 기간 먼저 확정 = {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-30·F-ACC-29 P5 첫 로그인과 대전 최초 기간 수신이 겹치면 확정 순서에 따라 건별 완료를 확인한다")
    void retentionRace(
            boolean retentionFirst,
            @Value("${spring.flyway.url}") String url,
            @Value("${spring.flyway.password}") String flywayPassword,
            @Autowired RegisterMigration register,
            @Autowired ApplyMigrationRetention retention,
            @Autowired TransactionTemplate tx)
            throws Exception {
        FirstLoginUpgradeTest.withRegistrations(url, flywayPassword, config -> {
            config.target("latest");
            if (!retentionFirst) {
                // 같은 서비스의 다른 선행 변경도 포함해 이번 예외를 열기 직전까지 올린다.
                var evidence = org.flywaydb.core.api.MigrationVersion.fromVersion("202612312244");
                var previous = java.util.Arrays.stream(config.load().info().all())
                        .map(org.flywaydb.core.api.MigrationInfo::getVersion)
                        .filter(version -> version != null && version.compareTo(evidence) < 0)
                        .max(java.util.Comparator.naturalOrder())
                        .orElseThrow();
                config.target(previous);
            }
            config.load().migrate();
            // 서비스와 경합하는 스레드 모두 기간 열 추가 전 등록을 복원한 시험 DB만 사용한다.
            doAnswer(call -> config.getDataSource().getConnection())
                    .when(source)
                    .getConnection();
            try {
                var period = prepareDaejeonRetention();
                var before = recheck(register, "002");
                assertThat(before.result()).isEqualTo("LINKED");
                assertThat(before.isFirstLoginPending()).isTrue();
                assertThat(before.firstLoginCompletedAt()).isNull();
                // 지연 재대조 도입 전 시험 DB에서만 현재 문자 발급기가 쓰는 빈 열을 빌린다.
                // 첫 로그인에는 설치 증빙을 쓰지 않는다. 경합·실제 Flyway 적용 전에 원래 스키마로 돌린다.
                if (!retentionFirst)
                    jdbc.sql("ALTER TABLE phone_challenge ADD COLUMN installation_cipher bytea")
                            .update();
                var cmd = approved();
                if (!retentionFirst) {
                    assertThat(count("phone_challenge WHERE installation_cipher IS NOT NULL"))
                            .isZero();
                    jdbc.sql("ALTER TABLE phone_challenge DROP COLUMN installation_cipher")
                            .update();
                }
                if (retentionFirst) {
                    var completed = afterLock(
                            tx,
                            () -> assertThat(retention
                                            .execute("002", period)
                                            .members()
                                            .getFirst()
                                            .result())
                                    .isEqualTo("APPLIED"),
                            () -> complete.execute(cmd));
                    assertThat(completed.result()).isEqualTo("COMPLETED");
                    assertThat(retention
                                    .execute("002", period)
                                    .members()
                                    .getFirst()
                                    .result())
                            .isEqualTo("UNCHANGED");
                    var daejeon = recheck(register, "002");
                    assertThat(daejeon.isFirstLoginPending()).isFalse();
                    assertThat(daejeon.firstLoginCompletedAt())
                            .isNotNull()
                            .isEqualTo(recheck(register, "001").firstLoginCompletedAt());
                    assertThat(count("""
                        outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'
                          AND payload->'accountRequestIds'=jsonb_build_array('002'::text)
                        """)).isOne();
                    return;
                }
                // #542. 이전 DB에서 ALREADY_LINKED로 끝났던 건은 API-ACC-62로 조회해도 기간이 비어 있다.
                var pending = afterLock(tx, () -> complete.execute(cmd), () -> recheck(register, "002"));
                assertThat(pending).isEqualTo(before);
                assertThatThrownBy(() -> jdbc.sql("""
                    UPDATE migration_source SET retention_years=1,retention_final_id='f1',
                        retention_previous_id='batch',retention_source_version='v1' WHERE tenant_id='002'
                    """).update())
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                        .hasStackTraceContaining("invalid retention predecessor");
                assertThat(recheck(register, "002")).isEqualTo(before);
                assertThat(recheck(register, "001").firstLoginCompletedAt()).isNotNull();
                assertThat(count("""
                    migration_source s JOIN migration_request r USING(tenant_id,source_id)
                    WHERE s.tenant_id='002' AND s.retention_years IS NULL AND NOT s.is_closed
                      AND r.account_id=s.account_id AND r.status='REGISTERED' AND r.hold_reason IS NULL
                      AND r.first_login_event_id IS NULL AND r.first_login_completed_at IS NULL
                    """)).isOne();
                assertThat(count("outbox_event WHERE tenant_id='002' AND event_type IN ('EV-ACC-12','EV-ACC-13')"))
                        .isZero();
                assertThat(count("""
                    outbox_event WHERE tenant_id='001' AND event_type='EV-ACC-12'
                      AND payload->'accountRequestIds'=jsonb_build_array('001'::text)
                    """)).isOne();

                // #777. API-ACC-62만으로는 복구되지 않는다. 기존 번호·판·기간으로 96 재전송 뒤 62에서 확인한다.
                config.target("latest").load().migrate();
                assertThatThrownBy(() -> jdbc.sql("""
                    UPDATE migration_source SET retention_years=1,retention_final_id='f1',
                        retention_previous_id='batch',retention_source_version='v1',
                        retention_rechecked_at=clock_timestamp() WHERE tenant_id='002'
                    """).update())
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                        .hasStackTraceContaining("missing late retention outcome");
                assertThat(recheck(register, "002")).isEqualTo(before);
                var seoul = recheck(register, "001");
                assertThat(retention.execute("002", period).members().getFirst().result())
                        .isEqualTo("APPLIED");
                assertThat(retention.execute("002", period).members().getFirst().result())
                        .isEqualTo("UNCHANGED");
                var recovered = recheck(register, "002");
                assertThat(recovered.isFirstLoginPending()).isFalse();
                assertThat(recovered.firstLoginCompletedAt()).isAfter(seoul.firstLoginCompletedAt());
                assertThat(recheck(register, "001")).isEqualTo(seoul);
                assertThat(count("""
                    migration_request r JOIN outbox_event o ON o.event_id=r.first_login_event_id
                    WHERE r.tenant_id='002' AND o.tenant_id='002' AND o.event_type='EV-ACC-12'
                    AND r.first_login_completed_at=(o.payload->>'completedAt')::timestamptz
                    AND o.payload->'accountRequestIds'=jsonb_build_array(r.request_id)
                    """)).isOne();
            } finally {
                doCallRealMethod().when(source).getConnection();
            }
        });
    }

    private ApplyMigrationRetention.Command duplicate(String id) {
        return new ApplyMigrationRetention.Command(
                "ORG",
                "batch",
                "v1",
                "f1",
                "batch",
                List.of(new ApplyMigrationRetention.Member(id, "SYS", "0001", null, 1)));
    }

    private void verifyDuplicate(
            ApplyMigrationRetention retention, ApplyMigrationRetention.Command original, TransactionTemplate tx)
            throws Exception {
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,
              first_result,first_reason,rejected_ref_hash)
            VALUES ('dup','002','batch','002','002',?,'LINKED',NULL,NULL),
                   ('wrong','002','batch','002','002',?,'HELD','DATA_REF_MISMATCH',repeat('f',64)),
                   ('ref','002','batch','002','002',repeat('e',64),'LINKED',NULL,NULL),
                   ('other','002','batch','002','final',?,'LINKED',NULL,NULL)
            """)
                .params(
                        AccountInputs.digest("fixture"),
                        AccountInputs.digest("fixture"),
                        AccountInputs.digest("fixture"))
                .update();
        for (String bad : List.of("wrong", "ref", "other")) {
            assertThat(retention
                            .execute("002", duplicate(bad))
                            .members()
                            .getFirst()
                            .result())
                    .isNotIn("APPLIED", "UNCHANGED");
            assertThat(count("migration_source WHERE tenant_id='002' AND retention_years IS NULL"))
                    .isOne();
        }
        var second = afterLock(
                tx,
                () -> {
                    var first =
                            retention.execute("002", duplicate("dup")).members().getFirst();
                    assertThat(first.accountRequestId()).isEqualTo("dup");
                    assertThat(first.result()).isEqualTo("APPLIED");
                },
                () -> retention.execute("002", original));
        assertThat(second.members().getFirst().result()).isEqualTo("UNCHANGED");
        assertThat(retention
                        .execute("002", duplicate("dup"))
                        .members()
                        .getFirst()
                        .result())
                .isEqualTo("UNCHANGED");
        assertThat(count("migration_request WHERE request_id='dup'")).isZero();
        assertThat(count("migration_receipt WHERE request_id='dup' AND first_result='LINKED'"))
                .isOne();
        assertThat(count("""
            outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'
              AND payload->'accountRequestIds'=jsonb_build_array('002'::text)
            """)).isOne();
    }

    private void verifyExpiredSource(ExpireMigrations expiry, RegisterMigration register) {
        expiry.execute();
        var command = new CloseMigration.Command(
                "ORG", "batch", List.of(new CloseMigration.Member("002", "SYS", "0001", null, "RETENTION_EXPIRED")));
        var replay = close.execute("002", command).members().getFirst();
        assertThat(replay.closeType()).isEqualTo("LINK_CLOSED");
        assertThat(replay.closedAt()).isNotNull();
        expiry.execute();
        assertThat(close.execute("002", command).members().getFirst()).isEqualTo(replay);
        assertThat(recheck(register, "002").reason()).isEqualTo("MIGRATION_CLOSED");
        assertThat(count("migration_match WHERE tenant_id='002'")).isZero();
        assertThat(count("migration_check WHERE tenant_id='002' AND is_replay_purged"))
                .isEqualTo(2);
        assertThat(count("migration_source WHERE tenant_id='002' AND is_closed AND legacy_member_cipher IS NULL"))
                .isOne();
        assertThat(count("""
            migration_request WHERE tenant_id='002' AND status='CLOSED' AND first_result='LINKED'
              AND check_id IS NULL AND input_hash IS NULL AND first_login_event_id IS NULL
            """)).isOne();
        assertThat(
                        count(
                                "migration_receipt WHERE tenant_id='002' AND first_result='LINKED' AND close_reason='RETENTION_EXPIRED'"))
                .isGreaterThanOrEqualTo(1);
        assertThat(count("account WHERE account_id='pending' AND status='ACTIVE'"))
                .isOne();
        assertThat(count("migration_match WHERE tenant_id='001'")).isOne();
        assertThat(
                        count(
                                "migration_request WHERE tenant_id='001' AND first_login_event_id IS NOT NULL AND status='REGISTERED'"))
                .isOne();
        assertThat(count("outbox_event WHERE tenant_id='002' AND event_type IN ('EV-ACC-12','EV-ACC-13')"))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "PRE_OPEN",
                "OPEN",
                "NAME_MISMATCH",
                "BIRTH_DATE_MISMATCH",
                "EXPIRED",
                "KEY",
                "MISSING",
                "RACE",
                "DUPLICATE",
                "ROTATED",
                "ROTATED_HOLD",
                "MISSING_KEY",
                "HELD_EXPIRY",
                "HELD_API",
                "PHONE_ROTATED"
            })
    @DisplayName("F-ACC-29 P5·F-ACC-30 서울 전환 뒤 대전의 최초 기간은 미완료 원천만 잠금 뒤 재대조한다")
    void lateRetention(
            String scenario,
            @Value("${spring.flyway.url}") String url,
            @Value("${spring.flyway.password}") String flywayPassword,
            @Autowired RegisterMigration register,
            @Autowired ApplyMigrationRetention retention,
            @Autowired ExpireMigrations expiry,
            @Autowired TransactionTemplate tx)
            throws Exception {
        FirstLoginUpgradeTest.withRegistrations(url, flywayPassword, config -> {
            config.target("latest").load().migrate();
            doAnswer(call -> config.getDataSource().getConnection())
                    .when(source)
                    .getConnection();
            try {
                var period = prepareDaejeonRetention();
                if (scenario.startsWith("ROTATED") || scenario.equals("MISSING_KEY")) {
                    doReturn(2L).when(data).version("identity");
                    doReturn(2L).when(data).version("birth-date");
                    jdbc.sql("""
                    UPDATE migration_match SET birth_date_key=?,birth_date_key_version=1 WHERE check_id='002'
                    """)
                            .param(data.digest("birth-date", 1, "PHONE_BIRTH_DATE", PHONE, BIRTH))
                            .update();
                }
                var cmd = approved();
                if (scenario.equals("RACE")) {
                    var reply = afterLock(tx, () -> complete.execute(cmd), () -> retention.execute("002", period));
                    assertThat(reply.members().getFirst().result()).isEqualTo("APPLIED");
                    assertThat(recheck(register, "002").firstLoginCompletedAt())
                            .isAfter(recheck(register, "001").firstLoginCompletedAt());
                    assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                            .isOne();
                    return;
                }
                complete.execute(cmd);
                var seoul = recheck(register, "001");
                var pending = recheck(register, "002");
                assertThat(pending.isFirstLoginPending()).isTrue();
                var wrong = new ApplyMigrationRetention.Command("ORG", "batch", "v2", "f2", "f1", period.members());
                assertThat(retention.execute("002", wrong).members().getFirst().reason())
                        .isEqualTo("PREVIOUS_MISMATCH");
                if (scenario.equals("EXPIRED") || scenario.startsWith("HELD_")) {
                    jdbc.sql("UPDATE migration_source SET legacy_member_cipher=? WHERE tenant_id='002'")
                            .param(data.seal("migration_source", "002", "legacy_member_cipher", "0001"))
                            .update();
                    jdbc.sql("""
                    INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
                    VALUES ('dup','002','batch','002','002',?,'LINKED')
                    """).param(AccountInputs.digest("fixture")).update();
                }
                switch (scenario) {
                    case "DUPLICATE" -> {
                        verifyDuplicate(retention, period, tx);
                        assertThat(recheck(register, "002").firstLoginCompletedAt())
                                .isAfter(seoul.firstLoginCompletedAt());
                        return;
                    }
                    case "PHONE_ROTATED" ->
                        jdbc.sql("UPDATE migration_match SET phone_key=?,phone_key_version=2 WHERE check_id='002'")
                                .param(data.digest("phone", 2, PHONE))
                                .update();
                    case "ROTATED", "ROTATED_HOLD", "MISSING_KEY" -> {
                        assertThat(count("citizen_profile WHERE identity_key_version=2 AND birth_date_key_version=2"))
                                .isOne();
                        if (scenario.equals("ROTATED_HOLD"))
                            jdbc.sql("UPDATE migration_match SET birth_date_key=repeat('e',64) WHERE check_id='002'")
                                    .update();
                        if (scenario.equals("MISSING_KEY")) {
                            doThrow(ACC_TEMPORARY_UNAVAILABLE.failure())
                                    .doCallRealMethod()
                                    .when(data)
                                    .digest("identity", 1, "PHONE_NAME", PHONE, NAME);
                            assertThat(retention
                                            .execute("002", period)
                                            .members()
                                            .getFirst()
                                            .reason())
                                    .isEqualTo("SOURCE_UNAVAILABLE");
                            assertThat(count("migration_source WHERE tenant_id='002' AND retention_years IS NULL"))
                                    .isOne();
                            assertThat(
                                            count(
                                                    "citizen_profile WHERE identity_key_version=2 AND birth_date_key_version=2"))
                                    .isOne();
                        }
                    }
                    case "HELD_EXPIRY", "HELD_API" -> {
                        jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE check_id='002'")
                                .update();
                        assertThat(retention
                                        .execute("002", period)
                                        .members()
                                        .getFirst()
                                        .result())
                                .isEqualTo("APPLIED");
                        expiry.execute();
                        assertThat(recheck(register, "002").reason()).isEqualTo("NAME_MISMATCH");
                        jdbc.sql(
                                        "UPDATE tenant_followup SET service_opened_at=clock_timestamp()-interval '1 year' WHERE tenant_id='002'")
                                .update();
                        if (scenario.equals("HELD_API")) {
                            var command = new CloseMigration.Command(
                                    "ORG",
                                    "batch",
                                    List.of(new CloseMigration.Member(
                                            "002", "SYS", "0001", null, "RETENTION_EXPIRED")));
                            assertThat(close.execute("002", command)
                                            .members()
                                            .getFirst()
                                            .closeType())
                                    .isEqualTo("LINK_CLOSED");
                        }
                        verifyExpiredSource(expiry, register);
                        assertThat(recheck(register, "001")).isEqualTo(seoul);
                        return;
                    }
                    case "EXPIRED" -> {
                        jdbc.sql(
                                        "UPDATE tenant_followup SET service_opened_at=clock_timestamp()-interval '1 year' WHERE tenant_id='002'")
                                .update();
                        assertThat(jdbc.sql("""
                            SELECT d.decision FROM tenant_followup f
                            CROSS JOIN (VALUES (-1),(0),(1)) AS delta(us)
                            CROSS JOIN LATERAL late_retention_decision(
                              '002','002','f1','batch','v1',1,
                              migration_deadline(f.service_opened_at,1) + delta.us * interval '1 microsecond') d
                            WHERE f.tenant_id='002' ORDER BY delta.us
                            """).query(String.class).list())
                                .containsExactly("MATCH", "EXPIRED", "EXPIRED");
                        jdbc.sql("UPDATE migration_match SET identity_key_version=9 WHERE check_id='002'")
                                .update();
                        assertThat(jdbc.sql("""
                            SELECT d.decision FROM tenant_followup f CROSS JOIN LATERAL late_retention_decision(
                              '002','002','f1','batch','v1',1,migration_deadline(f.service_opened_at,1)) d
                            WHERE f.tenant_id='002'
                            """).query(String.class).single()).isEqualTo("EXPIRED");
                    }
                    case "NAME_MISMATCH" ->
                        jdbc.sql("UPDATE migration_match SET identity_key=repeat('e',64) WHERE check_id='002'")
                                .update();
                    case "BIRTH_DATE_MISMATCH" ->
                        jdbc.sql(
                                        "UPDATE migration_match SET birth_date_key=repeat('f',64),birth_date_key_version=1 WHERE check_id='002'")
                                .update();
                    case "KEY" ->
                        doThrow(ACC_TEMPORARY_UNAVAILABLE.failure())
                                .doCallRealMethod()
                                .when(data)
                                .requireMigrationKeys(1L, 1L, null);
                    case "MISSING" ->
                        jdbc.sql("UPDATE first_login_application SET status='APPROVED' WHERE account_id='pending'")
                                .update();
                    case "PRE_OPEN" -> {
                        var replay = afterLock(
                                tx,
                                () -> assertThat(retention
                                                .execute("002", period)
                                                .members()
                                                .getFirst()
                                                .result())
                                        .isEqualTo("APPLIED"),
                                () -> retention.execute("002", period));
                        assertThat(replay.members().getFirst().result()).isEqualTo("UNCHANGED");
                        assertThat(recheck(register, "002").firstLoginCompletedAt())
                                .isAfter(seoul.firstLoginCompletedAt());
                        assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                                .isOne();
                        assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-13'"))
                                .isZero();
                        return;
                    }
                    case "OPEN" ->
                        jdbc.sql(
                                        "UPDATE tenant_followup SET service_opened_at=now()-interval '1 day' WHERE tenant_id='002'")
                                .update();
                    default -> throw new AssertionError(scenario);
                }
                if (scenario.equals("KEY") || scenario.equals("MISSING")) {
                    var held = retention.execute("002", period).members().getFirst();
                    assertThat(held.result()).isEqualTo("HELD");
                    assertThat(held.reason()).isEqualTo("SOURCE_UNAVAILABLE");
                    assertThat(
                                    count(
                                            "migration_source WHERE tenant_id='002' AND retention_years IS NULL AND retention_rechecked_at IS NULL"))
                            .isOne();
                    assertThat(count("outbox_event WHERE tenant_id='002' AND event_type IN ('EV-ACC-12','EV-ACC-13')"))
                            .isZero();
                    assertThat(recheck(register, "002")).isEqualTo(pending);
                    if (scenario.equals("MISSING"))
                        jdbc.sql("UPDATE first_login_application SET status='COMPLETED' WHERE account_id='pending'")
                                .update();
                    assertThat(recheck(register, "002")).isEqualTo(pending);
                }
                assertThat(retention.execute("002", period).members().getFirst().result())
                        .isEqualTo("APPLIED");
                assertThat(retention.execute("002", period).members().getFirst().result())
                        .isEqualTo("UNCHANGED");
                assertThat(recheck(register, "001")).isEqualTo(seoul);
                var result = recheck(register, "002");
                assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-13'"))
                        .isZero();
                if (scenario.startsWith("ROTATED") || scenario.equals("MISSING_KEY")) {
                    assertThat(count("citizen_profile WHERE identity_key_version=2 AND birth_date_key_version=2"))
                            .isOne();
                    assertThat(
                                    count(
                                            "migration_match WHERE check_id='002' AND identity_key_version=1 AND birth_date_key_version=1"))
                            .isOne();
                }
                if (scenario.equals("ROTATED_HOLD")) {
                    assertThat(result.reason()).isEqualTo("BIRTH_DATE_MISMATCH");
                    assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                            .isZero();
                    return;
                }
                if (scenario.equals("EXPIRED")) verifyExpiredSource(expiry, register);
                if (scenario.equals("EXPIRED") || scenario.endsWith("_MISMATCH")) {
                    assertThat(result.result()).isEqualTo(scenario.equals("EXPIRED") ? "CLOSED" : "HELD");
                    assertThat(result.reason()).isEqualTo(scenario.equals("EXPIRED") ? "MIGRATION_CLOSED" : scenario);
                    assertThat(result.firstLoginCompletedAt()).isNull();
                    assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                            .isZero();
                } else {
                    assertThat(result.firstLoginCompletedAt()).isAfter(seoul.firstLoginCompletedAt());
                    assertThat(result.isFirstLoginPending()).isFalse();
                    assertThat(count("outbox_event WHERE tenant_id='002' AND event_type='EV-ACC-12'"))
                            .isOne();
                }
            } finally {
                doCallRealMethod().when(source).getConnection();
            }
        });
    }

    @Test
    @DisplayName("F-ACC-30 D-ACC-78 완료 커밋과 겹친 API-ACC-62는 계정 잠금 뒤 완료 시각을 다시 읽는다")
    void overlappingLookup(@Autowired RegisterMigration register, @Autowired TransactionTemplate tx) throws Exception {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=?")
                .param(com.moduta.account.domain.AccountInputs.digest("fixture"))
                .update();
        var cmd = approved();
        var outcome = afterLock(tx, () -> complete.execute(cmd), () -> recheck(register, "001"));
        assertThat(outcome.isFirstLoginPending()).isFalse();
        assertThat(outcome.firstLoginCompletedAt()).isNotNull();
    }

    private <T> T afterLock(TransactionTemplate tx, Runnable first, Callable<T> call) throws Exception {
        try (var thread = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var pending = tx.execute(s -> {
                first.run();
                var lookup = thread.submit(call);
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(Duration.ofSeconds(15))
                        .until(() -> jdbc.sql("""
                            SELECT EXISTS (SELECT FROM pg_locks WHERE NOT granted
                              AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))
                            """).query(Boolean.class).single());
                return lookup;
            });
            return pending.get(15, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    private RegisterMigration.Outcome recheck(RegisterMigration register, String tenant) {
        var key = IdempotencyKey.of(
                UUID.randomUUID().toString(),
                new RequestActor(RequestActor.Type.SERVICE, tenant + ".integration"),
                new TenantId(tenant),
                Map.of());
        var member = new RegisterMigration.Member(tenant, "SYS", "0001", null, "fixture", null);
        return register.execute(
                        key,
                        new RegisterMigration.Command(
                                "ORG",
                                "legacy",
                                tenant,
                                Instant.parse("2026-12-27T00:00:00Z"),
                                "1",
                                "batch",
                                List.of(member)))
                .outcomes()
                .getFirst();
    }

    @Test
    @DisplayName("F-ACC-30 E8 이름 없이 생년월일만 제공한 기관은 생년월일 대조로 완료한다")
    void onlyBirth() {
        jdbc.sql(
                        "UPDATE migration_match SET identity_key=NULL,identity_key_version=NULL,birth_date_key=?,birth_date_key_version=1 WHERE tenant_id='001'")
                .param(data.digest("birth-date", 1, "PHONE_BIRTH_DATE", PHONE, BIRTH))
                .update();
        assertThat(complete.execute(approved()).result()).isEqualTo("COMPLETED");
        assertThat(count("migration_request WHERE first_login_event_id IS NOT NULL"))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-30 E2 번호·목적별 하루 10건 한도가 일반 가입을 막지 않는다")
    void quota(@Autowired Clock clock) {
        doReturn(Instant.parse("2026-12-29T03:00:00Z")).when(clock).instant();
        jdbc.sql("""
            INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,credential_version,
                 binding_hash,created_at,invalidated_at,expires_at)
            SELECT gen_random_uuid()::text,phone_key,1,'FIRST_LOGIN',account_id,1,repeat('a',64),
                timestamptz '2026-12-29 02:55:00Z',timestamptz '2026-12-29 03:00:00Z',timestamptz '2026-12-29 03:00:00Z' FROM citizen_profile CROSS JOIN generate_series(1,10)
            """).update();
        refuse(() -> start.execute(PHONE), ACC_CODE_RESEND_LIMITED);
        assertThat(signupStart.execute(PHONE).verificationId()).isNotBlank();
    }
}
