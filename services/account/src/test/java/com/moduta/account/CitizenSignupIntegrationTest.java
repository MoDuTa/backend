package com.moduta.account;

import static com.moduta.account.domain.AccountError.*;
import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.session.*;
import com.moduta.account.application.signup.*;
import com.moduta.account.infra.client.*;
import com.moduta.account.infra.credential.PasswordVerifier;
import com.moduta.common.core.error.*;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.user.CurrentUser;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-01 시민 전화번호 회원가입과 F-ACC-03·04·05 세션 */
@IntegrationTest
@SpringBootTest
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
class CitizenSignupIntegrationTest {
    @Autowired
    PhoneVerification phone;

    @Autowired
    StartPhoneChallenge start;

    @Autowired
    CheckSignupPhone availability;

    @Autowired
    SignupCitizen signup;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    LoginCitizen login;

    @Autowired
    SessionTokens tokens;

    @Autowired
    LogoutSession logout;

    @MockitoBean
    OctomoClient octomo;

    @MockitoBean
    PolicyClient policy;

    @org.springframework.test.context.DynamicPropertySource
    static void keys(org.springframework.test.context.DynamicPropertyRegistry registry) {
        AdminLoginIntegrationTest.config(registry);
        for (var purpose : List.of("phone", "identity", "cipher", "recovery")) {
            byte[] key = new byte[32];
            new java.security.SecureRandom().nextBytes(key);
            registry.add(
                    "moduta.account.protection." + purpose + ".keys.1",
                    () -> Base64.getEncoder().encodeToString(key));
        }
    }

    private static final String PHONE = "01000000001";
    private final String password = "New!1x" + UUID.randomUUID();

    @BeforeEach
    void setup() {
        when(octomo.arrived(anyString(), anyString())).thenReturn(true);
        when(policy.record(any())).thenAnswer(i -> {
            PolicyClient.Request req = i.getArgument(0);
            return ApiResponse.of(
                    new PolicyClient.Recorded(req.signupRequestId(), req.accountId(), "RECORDED", Instant.now()));
        });
    }

    private SignupCitizen.Command request() {
        var id = start.execute("+82 10-0000-0001").verificationId();
        var proof = phone.execute(PHONE, id);
        return new SignupCitizen.Command(
                Objects.requireNonNull(proof.signupProof()),
                PHONE,
                "Demo001",
                password,
                "테스트",
                new SignupCitizen.Consent(
                        "PHONE",
                        Objects.requireNonNull(proof.flowId()),
                        "show",
                        List.of(new PolicyClient.Choice("version", "TERMS_OF_SERVICE", true))));
    }

    @Test
    @DisplayName("F-ACC-01 동일 전화번호는 재요청을 제한하고 미도착은 소진하지 않고 인증은 한 번만 한다")
    void verifyPhone() {
        var c = start.execute(PHONE);
        assertThatThrownBy(() -> start.execute(PHONE))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_CODE_RESEND_LIMITED));
        when(octomo.arrived(PHONE, c.message())).thenReturn(false, true);
        assertThat(phone.execute(PHONE, c.verificationId()).result()).isEqualTo("PENDING");
        assertThat(phone.execute(PHONE, c.verificationId()).result()).isEqualTo("VERIFIED");
        assertThat(phone.execute(PHONE, c.verificationId()).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(jdbc.sql("SELECT message_cipher IS NULL AND attempt_count=0 FROM phone_challenge")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("F-ACC-01 동의 응답 유실 뒤 같은 요청을 이어가고 복구 코드는 한 번만 공개한다")
    void pending() {
        var command = request();
        doThrow(RemoteCallException.noResponse("policy", new java.io.IOException()))
                .doAnswer(i -> {
                    PolicyClient.Request req = i.getArgument(0);
                    return ApiResponse.of(new PolicyClient.Recorded(
                            req.signupRequestId(), req.accountId(), "RECORDED", Instant.now()));
                })
                .when(policy)
                .record(any());
        var first = signup.execute(command);
        assertThat(first.result()).isEqualTo("PENDING");
        assertThatThrownBy(() -> availability.execute(PHONE))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_SIGNUP_IN_PROGRESS));
        var next = signup.execute(command);
        assertThat(next.signupRequestId()).isEqualTo(first.signupRequestId());
        assertThat(next.recoveryCode()).isNotBlank();
        assertThat(signup.execute(command).recoveryCode()).isNull();
        verify(policy, times(2)).record(any());
    }

    @Test
    @DisplayName("F-ACC-01 필수 동의 최종 거절은 미완료 계정과 전화번호를 정리한다")
    void rejected() {
        doThrow(RemoteCallException.error("policy", 409, "POL_REQUIRED_NOT_AGREED"))
                .when(policy)
                .record(any());
        var command = request();
        assertThatThrownBy(() -> signup.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_CONSENT_REJECTED));
        assertThat(jdbc.sql("SELECT count(*) FROM account").query(Integer.class).single())
                .isZero();
        assertThat(jdbc.sql("SELECT event_type FROM outbox_event")
                        .query(String.class)
                        .single())
                .isEqualTo("EV-ACC-01");
    }

    @Test
    @DisplayName("F-ACC-03·04·05 토큰 재사용은 원래 세션만 끝내고 새 로그인은 유지한다")
    void session() {
        signup.execute(request());
        var command = new LoginCitizen.Command("demo001", password, true);
        var session = Objects.requireNonNull(login.execute(command).session());
        assertThat(session.getSessionAbsoluteExpiresAt()).isAfter(Instant.now().plus(Duration.ofDays(13)));
        String token = session.getRefreshToken();
        tokens.execute(token);
        assertThatThrownBy(() -> tokens.execute(token))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_TOKEN_REUSED));
        var other = Objects.requireNonNull(login.execute(command).session());
        assertThatThrownBy(() -> tokens.execute(token))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_TOKEN_INVALID));
        assertThat(logout.execute(new LogoutSession.Logout(session.getAccessToken(), null)))
                .isEqualTo("NOT_CURRENT");
        assertThat(logout.execute(new LogoutSession.Logout(other.getAccessToken(), null)))
                .isEqualTo("ENDED");
    }

    @Test
    @DisplayName("F-ACC-01 전화번호 불일치 다섯 번이면 인증 요청을 폐기하고 진짜 번호로도 쓸 수 없다")
    void mismatch() {
        var challenge = start.execute(PHONE);
        for (int i = 0; i < 5; i++)
            assertThat(phone.execute("01000000002", challenge.verificationId()).result())
                    .isEqualTo("CODE_UNUSABLE");
        assertThat(phone.execute(PHONE, challenge.verificationId()).result()).isEqualTo("CODE_UNUSABLE");
        verifyNoInteractions(octomo);
        assertThat(jdbc.sql(
                                "SELECT message_cipher IS NULL AND invalidated_at IS NOT NULL AND attempt_count=5 FROM phone_challenge")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Autowired
    com.moduta.account.domain.PersonalData data;

    private void rejectSignup(SignupCitizen.Command command, com.moduta.account.domain.AccountError expected) {
        assertThatThrownBy(() -> signup.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private SignupCitizen.Command anotherName(SignupCitizen.Command request, String name) {
        return new SignupCitizen.Command(request.signupProof(), PHONE, "demo002", password, name, request.consent());
    }

    @Test
    @DisplayName("F-ACC-01 A5·A6 이름과 무관하게 중복 가입을 거절하고 원래 번호와 세션을 유지한다")
    void existingMemberKeepsPhoneAndSession() {
        var member = signup.execute(request());
        var active = Objects.requireNonNull(login.execute(new LoginCitizen.Command("demo001", password, false))
                .session());
        var id = Objects.requireNonNull(member.userId());
        var oldVersion = jdbc.sql("SELECT credential_version FROM account WHERE account_id=?")
                .param(id)
                .query(Long.class)
                .single();
        var same = anotherProof(id);
        availability.execute(PHONE);
        rejectSignup(same, ACC_PHONE_UNAVAILABLE);
        rejectSignup(anotherName(same, "다른사람"), ACC_SIGNUP_PROOF_INVALID);
        rejectSignup(anotherName(anotherProof(id), "다른사람"), ACC_PHONE_UNAVAILABLE);
        verify(policy).record(any());
        assertThat(jdbc.sql("SELECT count(*) FROM account WHERE role_code='CITIZEN'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql(
                                "SELECT credential_version FROM account JOIN citizen_profile USING(account_id) WHERE account_id=? AND status='ACTIVE' AND phone_key=? AND phone_detached_at IS NULL")
                        .params(id, data.digest("phone", 1, PHONE))
                        .query(Long.class)
                        .single())
                .isEqualTo(oldVersion);
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-11','EV-ACC-13')")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(logout.execute(new LogoutSession.Logout(active.getAccessToken(), null)))
                .isEqualTo("ENDED");
    }

    private SignupCitizen.Command anotherProof(String id) {
        var proof = UUID.randomUUID().toString();
        var flow = UUID.randomUUID().toString();
        jdbc.sql(
                        "INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,flow_id,expires_at) SELECT ?,'PHONE','ISSUED',phone_key,?,now()+interval '30 minutes' FROM citizen_profile WHERE account_id=?")
                .params(com.moduta.account.domain.AccountInputs.digest(proof), flow, id)
                .update();
        var consent = new SignupCitizen.Consent(
                "PHONE",
                flow,
                "new-presentation",
                List.of(new PolicyClient.Choice("version", "TERMS_OF_SERVICE", true)));
        return new SignupCitizen.Command(proof, PHONE, "demo002", password, "테 스 트", consent);
    }

    @Test
    @DisplayName("F-ACC-01 A1 10분 넘은 가입 처리 중 신청만 정리하고 새 가입을 허용한다")
    void onlyExpiredPendingApplicationCanBeReplaced() {
        doThrow(RemoteCallException.noResponse("policy", new java.io.IOException()))
                .doAnswer(i -> {
                    PolicyClient.Request req = i.getArgument(0);
                    return ApiResponse.of(new PolicyClient.Recorded(
                            req.signupRequestId(), req.accountId(), "RECORDED", Instant.now()));
                })
                .when(policy)
                .record(any());
        var original = request();
        assertThat(signup.execute(original).result()).isEqualTo("PENDING");
        var id = jdbc.sql("SELECT account_id FROM account WHERE status='JOINING'")
                .query(String.class)
                .single();
        var next = anotherProof(id);
        rejectSignup(next, ACC_SIGNUP_IN_PROGRESS);
        jdbc.sql("UPDATE account SET created_at=now()-interval '11 minutes' WHERE account_id=?")
                .param(id)
                .update();
        assertThat(signup.execute(next).result()).isEqualTo("COMPLETED");
        rejectSignup(original, ACC_SIGNUP_PROOF_INVALID);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-ACC-01'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @MockitoSpyBean
    PasswordVerifier verifier;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    ChangePassword changePassword;

    @Test
    @DisplayName("F-ACC-01 A4 이관 등록이 번호 조회 직후 먼저 커밋되면 임시 계정은 남기지 않고 가입 증표를 무효화한다")
    void migrationWinsDuringSignup() {
        var attempt = request();
        var migration = new TransactionTemplate(transactions);
        migration.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // 번호 점유 조회가 끝나고 가입 프로필을 넣기 전에 별도 트랜잭션에서 이관을 확정한다.
        doAnswer(invocation -> {
                    migration.executeWithoutResult(s -> firstLoginProfile("migrated"));
                    return invocation.callRealMethod();
                })
                .when(verifier)
                .hash(password);

        rejectSignup(attempt, ACC_PHONE_UNAVAILABLE);
        assertThat(jdbc.sql("SELECT status FROM signup_proof WHERE proof_type='PHONE'")
                        .query(String.class)
                        .single())
                .isEqualTo("INVALID");
        rejectSignup(attempt, ACC_SIGNUP_PROOF_INVALID);
        assertThat(jdbc.sql("SELECT account_id FROM account WHERE role_code='CITIZEN'")
                        .query(String.class)
                        .list())
                .containsExactly("migrated");
        assertThat(jdbc.sql("SELECT phone_key FROM citizen_profile WHERE account_id='migrated'")
                        .query(String.class)
                        .single())
                .isEqualTo(data.digest("phone", 1, PHONE));
        verifyNoInteractions(policy);
    }

    @Test
    @DisplayName("F-ACC-07 E5 비밀번호 검증 도중 탈퇴가 접수되면 자격과 재설정 요청을 유지한다")
    void withdrawalDuringPasswordCheck() {
        String id = Objects.requireNonNull(signup.execute(request()).userId());
        login.execute(new LoginCitizen.Command("demo001", password, false));
        var user = jdbc.sql("SELECT session_id,session_version FROM login_session WHERE account_id=?")
                .param(id)
                .query((r, n) ->
                        new CurrentUser(id, UserRole.CITIZEN, null, r.getString(1), r.getLong(2), "NORMAL", null, null))
                .single();
        var credentials = jdbc.sql("SELECT password_hash,credential_version FROM account WHERE account_id=?")
                .param(id);
        var before = credentials.query().singleRow();
        jdbc.sql("""
                INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,
                    credential_version,binding_hash,expires_at,verified_at)
                SELECT 'reset',p.phone_key,p.phone_key_version,'RESET',a.account_id,a.credential_version,
                    repeat('b',64),now()+interval '5 minutes',now()
                FROM account a JOIN citizen_profile p USING(account_id) WHERE a.account_id=?
                """).param(id).update();
        doAnswer(invocation -> {
                    var valid = invocation.callRealMethod();
                    jdbc.sql("UPDATE account SET status='WITHDRAWING',state_version=state_version+1 WHERE account_id=?")
                            .param(id)
                            .update();
                    return valid;
                })
                .when(verifier)
                .matches(eq(password), anyString());

        var change = new ChangePassword.Command(password, "Next!2x" + UUID.randomUUID());
        assertThatThrownBy(() -> changePassword.execute(user, change))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_CREDENTIAL_CHANGED));
        assertThat(credentials.query().singleRow()).isEqualTo(before);
        assertThat(jdbc.sql("SELECT invalidated_at IS NULL FROM phone_challenge WHERE challenge_id='reset'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    private void firstLoginProfile(String id) {
        jdbc.sql("INSERT INTO account(account_id,role_code,status) VALUES (?,'CITIZEN','FIRST_LOGIN')")
                .param(id)
                .update();
        jdbc.sql(
                        "INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,identity_key,identity_key_version,identity_key_source) VALUES (?,'CITIZEN',?,1,?,?,1,'PHONE_NAME')")
                .params(
                        id,
                        data.digest("phone", 1, PHONE),
                        data.seal("citizen_profile", id, "phone_cipher", PHONE),
                        data.digest("identity", 1, "PHONE_NAME", PHONE, "테스트"))
                .update();
    }

    @Test
    @DisplayName("F-ACC-01 A4·A7 이관 번호는 이름과 무관하게 같은 응답으로 거절하고 증표를 한 번만 소비한다")
    void protectMigratedNumber() {
        var attempt = request();
        firstLoginProfile("migrated");
        availability.execute(PHONE);
        rejectSignup(anotherName(attempt, "다른사람"), ACC_PHONE_UNAVAILABLE);
        jdbc.sql("UPDATE citizen_profile SET verified_at=now() WHERE account_id='migrated'")
                .update();
        rejectSignup(anotherName(attempt, "테 스 트"), ACC_SIGNUP_PROOF_INVALID);
        var same = anotherProof("migrated");
        rejectSignup(same, ACC_PHONE_UNAVAILABLE);
        rejectSignup(anotherName(same, "다른사람"), ACC_SIGNUP_PROOF_INVALID);
        assertThat(jdbc.sql("SELECT count(*) FROM signup_proof WHERE status='INVALID'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        verifyNoInteractions(policy);
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM account JOIN citizen_profile USING(account_id) WHERE account_id='migrated' AND status='FIRST_LOGIN' AND phone_key=? AND identity_key=? AND phone_detached_at IS NULL")
                        .params(data.digest("phone", 1, PHONE), data.digest("identity", 1, "PHONE_NAME", PHONE, "테스트"))
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-11','EV-ACC-13')")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-01·29 첫 로그인 전 번호도 DB 고유 제약으로 중복을 막는다")
    void uniqueEvenBeforeVerification() {
        firstLoginProfile("first");
        assertThatThrownBy(() -> firstLoginProfile("other"))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class)
                .hasMessageContaining("uq_citizen_profile_phone");
    }

    @Test
    @DisplayName("F-ACC-03 A2 과거에 번호가 분리된 계정은 로그인 시 새 번호 확인을 요구한다")
    void existingDetachedAccount() {
        var member = signup.execute(request());
        jdbc.sql(
                        "UPDATE citizen_profile SET phone_key=NULL,phone_key_version=NULL,phone_cipher=NULL,verified_at=NULL,identity_key=NULL,identity_key_version=NULL,identity_key_source=NULL,phone_detached_at=now() WHERE account_id=?")
                .param(Objects.requireNonNull(member.userId()))
                .update();
        var result = login.execute(new LoginCitizen.Command("demo001", password, false));
        assertThat(result.result()).isEqualTo("PHONE_REQUIRED");
        assertThat(result.session()).isNull();
        assertThat(result.rephoneProof()).isNotBlank();
    }
}
