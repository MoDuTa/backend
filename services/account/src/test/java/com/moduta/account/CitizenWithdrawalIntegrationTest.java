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
import com.moduta.account.application.signup.RegisterMigration;
import com.moduta.account.application.withdrawal.*;
import com.moduta.account.application.withdrawal.ApplyWithdrawal.*;
import com.moduta.account.config.WithdrawalReplaySettings;
import com.moduta.account.domain.*;
import com.moduta.account.infra.client.*;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.*;
import com.moduta.common.core.idempotency.*;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.user.CurrentUser;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.dao.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-09 시민 회원 탈퇴, F-ACC-10 탈퇴 결과 조회, F-ACC-26 시민 탈퇴 결과 재확인 */
@IntegrationTest
@SpringBootTest(properties = "spring.data.redis.connect-timeout=3s")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
class CitizenWithdrawalIntegrationTest {
    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    RegisterMigration register;

    @Autowired
    PersonalData personal;

    @Autowired
    JsonMapper json;

    @Autowired
    IssueWithdrawalReceipt issue;

    @Autowired
    ApplyWithdrawal apply;

    @Autowired
    FindWithdrawalResult find;

    @Autowired
    RecheckWithdrawals recheck;

    @MockitoSpyBean
    WithdrawalReplaySettings replaySettings;

    @MockitoSpyBean
    Outbox outbox;

    @Autowired
    StartSocialAuthorization start;

    @Autowired
    CompleteSocialAuthorization finish;

    @Autowired
    org.springframework.data.redis.core.StringRedisTemplate redis;

    @MockitoBean
    RentalWithdrawalClient rental;

    @MockitoBean
    BillingWithdrawalClient billing;

    @MockitoBean
    Passwords passwords;

    @MockitoBean
    DatabaseTime time;

    @MockitoBean
    SocialProvider provider;

    @MockitoSpyBean
    PlatformTransactionManager transactions;

    @MockitoSpyBean
    SessionStore sessions;

    @MockitoSpyBean
    LoginAudit audit;

    @MockitoSpyBean
    ConsumeWithdrawalProof consume;

    private volatile Instant now;
    private final CurrentUser user = member("alice");

    private static CurrentUser member(String id) {
        return new CurrentUser(id, UserRole.CITIZEN, null, id + "-session", 1L, null, null, null);
    }

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry registry) {
        SocialAccountIntegrationTest.config(registry);
        var key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        registry.add(
                "moduta.account.protection.migration.keys.1",
                () -> Base64.getEncoder().encodeToString(key));
    }

    @BeforeEach
    void setup() {
        now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        when(time.now()).thenAnswer(i -> now);
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at,session_version)
            VALUES ('alice','CITIZEN','ACTIVE','alice','$argon2id$v=19$fixture',now(),1)
            """).update();
        jdbc.sql("""
            INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at)
            VALUES ('alice','CITIZEN',?,1,decode('01'||repeat('ee',50),'hex'),now())
            """).param(AccountInputs.digest("alice")).update();
        session(user);
        when(passwords.matches(eq("correct"), anyString())).thenReturn(true);
        when(rental.lock(anyString(), any())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            var request = i.getArgument(1, RentalWithdrawalClient.Request.class);
            assertThat(i.getArgument(0, String.class))
                    .isEqualTo(request.userId() + ":" + request.withdrawalRequestId());
            assertThat(text("SELECT status FROM account WHERE account_id=?", request.userId()))
                    .isEqualTo("WITHDRAWING");
            assertThat(text(
                            "SELECT operation FROM session_sync WHERE account_id=? ORDER BY record_no DESC LIMIT 1",
                            request.userId()))
                    .isEqualTo("RESTRICT");
            return lockedRental();
        });
        when(billing.lock(anyString(), any())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            var request = i.getArgument(1, BillingWithdrawalClient.Request.class);
            assertThat(i.getArgument(0, String.class))
                    .isEqualTo(request.userId() + ":" + request.withdrawalRequestId());
            assertThat(text(
                            "SELECT rental_lock FROM withdrawal_request WHERE withdrawal_id=?",
                            request.withdrawalRequestId()))
                    .isEqualTo("APPROVED");
            return lockedBilling();
        });
    }

    private void session(CurrentUser who) {
        redis.delete("account:session:" + who.userId());
        jdbc.sql("""
            INSERT INTO login_session(account_id,session_id,session_version,record_no,login_at,absolute_expires_at,is_auto_login)
            VALUES (?,?,1,0,now(),now()+interval '1 day',false)
            """).params(who.userId(), who.sessionId()).update();
    }

    private ApiResponse<RentalWithdrawalClient.Reply> lockedRental() {
        return ApiResponse.of(new RentalWithdrawalClient.Reply("LOCKED", null, false, now));
    }

    private ApiResponse<BillingWithdrawalClient.Reply> lockedBilling() {
        return ApiResponse.of(new BillingWithdrawalClient.Reply("LOCKED", "PROCESSING", 2, List.of()));
    }

    private void reject(String code) {
        doReturn(ApiResponse.of(new RentalWithdrawalClient.Reply("REJECTED", code, false, null)))
                .when(rental)
                .lock(anyString(), any());
    }

    private void unavailable() {
        doThrow(RemoteCallException.noResponse("rental", new java.io.IOException()))
                .when(rental)
                .lock(anyString(), any());
    }

    private String text(String sql, Object... args) {
        return jdbc.sql(sql).params(args).query(String.class).single();
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private String token() {
        return issue.execute(user).receipt();
    }

    private Command command(String token) {
        return new Command(token, new Verification("PASSWORD", "correct", null), true, true);
    }

    private void fails(AccountError expected, Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    @Test
    @DisplayName("F-ACC-09 P1 접수 저장이 지연되어도 커밋 뒤 8초 안에 받은 승인으로 확정한다")
    void slowAcceptance() {
        doAnswer(i -> {
                    now = now.plusSeconds(3);
                    return i.callRealMethod();
                })
                .when(audit)
                .changed(eq("WITHDRAWAL_ACCEPTED"), anyString(), anyString(), anyString(), isNull(), any());
        doAnswer(i -> {
                    now = now.plusMillis(2750);
                    return lockedRental();
                })
                .when(rental)
                .lock(anyString(), any());
        doAnswer(i -> {
                    now = now.plusMillis(2750);
                    return lockedBilling();
                })
                .when(billing)
                .lock(anyString(), any());
        var result = apply.execute(user, command(token()));
        assertThat(result.status()).isEqualTo("CONFIRMED");
        assertThat(count("withdrawal_request WHERE first_deadline=accepted_at+interval '11 seconds'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-06' AND payload->>'actorType'='USER'"))
                .isEqualTo(2);
    }

    private void advance() {
        now = jdbc.sql("SELECT next_check_at FROM withdrawal_request")
                .query((rs, n) -> rs.getTimestamp(1).toInstant())
                .single();
    }

    @Test
    @DisplayName("API-ACC-76·26·15 F-ACC-09 기본 증표만 발급 후 승인하면 개인정보를 지우고 공개 조회에는 결과만 준다")
    void endpoints() throws Exception {
        var headers = fromGateway()
                .user(UserRole.CITIZEN, "alice")
                .header("X-Session-ID", "alice-session")
                .header("X-Session-Version", "1");
        var raw = mvc.perform(post("/me/account/withdrawal-receipts").with(headers))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresAt").isString())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String token = json.readTree(raw).path("data").path("receipt").asString();
        assertThat(count("withdrawal_request")).isZero();
        assertThat(find.execute(token)).isEqualTo(new FindWithdrawalResult.Result("NOT_RECEIVED", null, true));
        mvc.perform(post("/me/account/withdrawals")
                        .with(headers)
                        .contentType("application/json")
                        .content(json.writeValueAsString(command(token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.withdrawalRequestId").isString())
                .andExpect(jsonPath("$.data.acceptedAt").isString());
        mvc.perform(post("/account/withdrawal-results")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("receipt", token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.canResubmit").value(false))
                .andExpect(jsonPath("$.data.userId").doesNotExist())
                .andExpect(jsonPath("$.data.withdrawalRequestId").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("alice"))));
        assertThat(text("SELECT receipt_hash FROM withdrawal_request")).isEqualTo(AccountInputs.digest(token));
        assertThat(count("account WHERE status='WITHDRAWN' AND login_id IS NULL AND password_hash IS NULL"))
                .isOne();
        assertThat(count("login_session")).isZero();
        assertThat(count("citizen_profile")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-02' AND payload->>'reason'='WITHDRAWAL_CONFIRMED'"))
                .isOne();
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-04' AND tenant_id IS NULL AND NOT jsonb_exists(payload,'accountRequestIds')"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-06'")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-09 E1·E4, F-ACC-10 E4 변조·타인 증표, 두 동의 누락과 잘못된 본인 확인은 접수하지 않는다")
    void invalid() {
        var token = token();
        var bad = token.substring(0, 40) + (token.charAt(40) == 'a' ? 'b' : 'a') + token.substring(41);
        fails(ACC_INVALID_REQUEST, () -> find.execute(bad));
        fails(ACC_INVALID_REQUEST, () -> find.execute("wr_bad"));
        fails(ACC_INVALID_REQUEST, () -> apply.execute(member("bravo"), command(token)));
        fails(ACC_INVALID_REQUEST, () -> apply.execute(user, command(bad)));
        fails(ACC_CONSENT_REQUIRED, () -> apply.execute(user, new Command(token, null, null, true)));
        fails(ACC_CONSENT_REQUIRED, () -> apply.execute(user, new Command(token, null, true, false)));
        fails(
                ACC_PASSWORD_MISMATCH,
                () -> apply.execute(user, new Command(token, new Verification("PASSWORD", "wrong", null), true, true)));
        fails(
                ACC_REAUTH_PROOF_INVALID,
                () -> apply.execute(
                        user, new Command(token, new Verification("SOCIAL_REAUTH", null, "unknown"), true, true)));
        assertThat(count("withdrawal_request")).isZero();
        assertThat(count("session_sync")).isZero();
        verifyNoInteractions(rental, billing);
    }

    @Test
    @DisplayName("F-ACC-10 E1·E3와 F-ACC-09 E2 미접수는 발급부터, 접수한 건은 접수부터 24시간 미만만 허용한다")
    void boundaries() {
        var token = token();
        var unused = token();
        now = now.plusSeconds(86399);
        assertThat(find.execute(token).canResubmit()).isTrue();
        reject("FEE_PENDING");
        var response = apply.execute(user, command(token));
        now = now.plusSeconds(1);
        assertThat(find.execute(unused)).isEqualTo(new FindWithdrawalResult.Result("EXPIRED", null, false));
        fails(ACC_WITHDRAWAL_RECEIPT_EXPIRED, () -> apply.execute(user, command(unused)));
        assertThat(find.execute(token).status()).isEqualTo("RESTORED");
        assertThat(apply.execute(user, new Command(token, null, null, null))).isEqualTo(response);
        now = response.acceptedAt().plusSeconds(86400);
        assertThat(find.execute(token)).isEqualTo(new FindWithdrawalResult.Result("EXPIRED", null, false));
        fails(ACC_WITHDRAWAL_RECEIPT_EXPIRED, () -> apply.execute(user, command(token)));
    }

    private org.springframework.test.web.servlet.ResultActions submitWithdrawal(String receipt) throws Exception {
        return mvc.perform(post("/me/account/withdrawals")
                .with(fromGateway()
                        .user(UserRole.CITIZEN, "alice")
                        .header("X-Session-ID", "alice-session")
                        .header("X-Session-Version", "1"))
                .contentType("application/json")
                .content(json.writeValueAsString(command(receipt))));
    }

    private org.springframework.test.web.servlet.ResultActions withdrawalResult(String receipt) throws Exception {
        return mvc.perform(post("/account/withdrawal-results")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("receipt", receipt))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canResubmit").value(false));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("API-ACC-26 F-ACC-09 E2 접수 대조 전 세션 조회 장애는 503이고 새로 접수하지 않는다")
    void unavailableSessionBeforeLookup(boolean locked) throws Exception {
        var receipt = token();
        doThrow(new DataAccessResourceFailureException("offline"))
                .when(sessions)
                .find("alice", locked);
        submitWithdrawal(receipt)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_RESULT_UNCONFIRMED"));
        assertThat(count("withdrawal_request")).isZero();
        verifyNoInteractions(rental, billing);
    }

    @Test
    @DisplayName("API-ACC-26 F-ACC-09 E2 접수 트랜잭션을 시작하지 못하면 503이고 같은 증표로 미접수를 확인한다")
    void unavailableIntakeTransaction() throws Exception {
        var receipt = token();
        doThrow(new CannotCreateTransactionException("offline"))
                .doCallRealMethod()
                .when(transactions)
                .getTransaction(any());

        submitWithdrawal(receipt)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_RESULT_UNCONFIRMED"));

        assertThat(count("withdrawal_request")).isZero();
        assertThat(find.execute(receipt)).isEqualTo(new FindWithdrawalResult.Result("NOT_RECEIVED", null, true));
        verifyNoInteractions(rental, billing);
    }

    @Test
    @DisplayName("API-ACC-26 F-ACC-09 E2 접수 커밋 응답을 잃으면 503이고 같은 증표로 접수된 한 건을 확인한다")
    void lostIntakeCommitResponse() throws Exception {
        var receipt = token();
        doAnswer(invocation -> {
                    invocation.callRealMethod();
                    throw new TransactionSystemException("commit response lost");
                })
                .doCallRealMethod()
                .when(transactions)
                .commit(any());

        submitWithdrawal(receipt)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_RESULT_UNCONFIRMED"));

        assertThat(find.execute(receipt)).isEqualTo(new FindWithdrawalResult.Result("PENDING", null, false));
        assertThat(apply.execute(user, new Command(receipt, null, null, null)).status())
                .isEqualTo("PENDING");
        assertThat(count("withdrawal_request")).isOne();
        verifyNoInteractions(rental, billing);
    }

    @Test
    @DisplayName("API-ACC-15·26 R-ACC-16 증표 검증 키 장애는 503이고 복구 후 같은 증표를 쓸 수 있다")
    void unavailableReceiptKey(@Autowired org.springframework.core.env.ConfigurableEnvironment env) throws Exception {
        var receipt = token();
        var sources = env.getPropertySources();
        sources.addFirst(new org.springframework.core.env.MapPropertySource(
                "offline-cipher",
                Map.of("moduta.account.protection.cipher.keys." + personal.version("cipher"), "invalid-key")));
        try {
            submitWithdrawal(receipt)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
            mvc.perform(post("/account/withdrawal-results")
                            .with(fromGateway())
                            .contentType("application/json")
                            .content(json.writeValueAsString(Map.of("receipt", receipt))))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
            assertThat(count("withdrawal_request")).isZero();
            verifyNoInteractions(rental, billing);
        } finally {
            sources.remove("offline-cipher");
        }
        assertThat(find.execute(receipt).canResubmit()).isTrue();
    }

    @Test
    @DisplayName("F-ACC-10 E2 원본 조회 장애는 503이고 미접수로 바꾸지 않는다")
    void unavailableSource() throws Exception {
        var token = token();
        doThrow(new DataAccessResourceFailureException("offline")).when(time).now();
        mvc.perform(post("/account/withdrawal-results")
                        .with(fromGateway())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("receipt", token))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_RESULT_UNCONFIRMED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RENTAL_IN_PROGRESS", "FEE_PENDING"})
    @DisplayName("F-ACC-09 A2 S3 E1 Rental 거절은 isFinal=false여도 원복하고 Billing을 부르지 않는다")
    void rentalDenied(String code) {
        reject(code);
        String token = token();
        var result = apply.execute(user, command(token));
        assertThat(result.status()).isEqualTo("RESTORED");
        assertThat(result.rejectCategory()).isEqualTo(code);
        assertThat(find.execute(token)).isEqualTo(new FindWithdrawalResult.Result("RESTORED", code, false));
        verifyNoInteractions(billing);
        assertThat(text("SELECT status FROM account")).isEqualTo("ACTIVE");
        assertThat(text("SELECT session_id FROM login_session")).isEqualTo("alice-session");
        assertThat(count("session_sync WHERE operation='RESTORE'")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-03'")).isOne();
        assertThat(count("outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-04')"))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "ARREARS,PAYMENT_ARREARS",
        "ORDER_PENDING,PAYMENT_ARREARS",
        "ARREARS_PAYMENT_CHECKING,PAYMENT_ARREARS",
        "PASS_REFUND_CHECKING,REFUND_IN_PROGRESS",
        "DIFF_REFUND_OPEN,REFUND_IN_PROGRESS"
    })
    @DisplayName("F-ACC-09 A2 API-BIL-23 복수 거절이면 결제·미납 사유를 먼저 표시하고 잠금 해제를 요청한다")
    void billingDenied(String reason, String expected) {
        var blocks = List.of(
                new BillingWithdrawalClient.Block("DIFF_REFUND_OPEN", 1), new BillingWithdrawalClient.Block(reason, 1));
        doReturn(ApiResponse.of(new BillingWithdrawalClient.Reply("BLOCKED", null, null, blocks)))
                .when(billing)
                .lock(anyString(), any());
        String token = token();
        var result = apply.execute(user, command(token));
        assertThat(result.rejectCategory()).isEqualTo(expected);
        assertThat(text("SELECT rental_lock||'/'||billing_lock FROM withdrawal_request"))
                .isEqualTo("APPROVED/REJECTED");
        assertThat(text("SELECT payload->>'withdrawalRequestId' FROM outbox_event WHERE event_type='EV-ACC-03'"))
                .isEqualTo(result.withdrawalRequestId());
        assertThat(find.execute(token).rejectCategory()).isEqualTo(expected);
    }

    @Test
    @DisplayName("F-ACC-10·09 A1 #524 기존 REQUEST_IN_PROGRESS는 그대로 읽고 미지원 분류는 DB가 거절한다")
    void compatibility() {
        reject("RENTAL_IN_PROGRESS");
        String token = token();
        apply.execute(user, command(token));
        jdbc.sql("UPDATE withdrawal_request SET reject_reason='REQUEST_IN_PROGRESS'")
                .update();
        assertThat(find.execute(token).rejectCategory()).isEqualTo("REQUEST_IN_PROGRESS");
        assertThat(apply.execute(user, new Command(token, null, null, null)).rejectCategory())
                .isEqualTo("REQUEST_IN_PROGRESS");
        assertThatThrownBy(() -> jdbc.sql("UPDATE withdrawal_request SET reject_reason='ALREADY_RELEASED'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_withdrawal_request_category");
        assertThatThrownBy(() -> jdbc.sql("UPDATE withdrawal_request SET reject_reason=NULL")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_withdrawal_request_reason");
        verify(rental).lock(anyString(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RENTAL_IN_PROGRESS", "FEE_PENDING"})
    @DisplayName("API-ACC-26·15 F-ACC-09 A1·A2, F-ACC-10 E3 신규 사유와 기존 사유를 증표별로 접수 후 24시간 미만만 반환한다")
    void legacyReasonByReceipt(String code) throws Exception {
        String oldReceipt = token();
        now = now.plusSeconds(60);
        reject("RENTAL_IN_PROGRESS");
        var old = apply.execute(user, command(oldReceipt));
        assertThat(jdbc.sql("UPDATE withdrawal_request SET reject_reason='REQUEST_IN_PROGRESS' WHERE withdrawal_id=?")
                        .param(old.withdrawalRequestId())
                        .update())
                .isOne();

        now = now.plusSeconds(60);
        reject(code);
        String fresh = token();
        submitWithdrawal(fresh)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESTORED"))
                .andExpect(jsonPath("$.data.rejectCategory").value(code));

        now = old.acceptedAt().plusSeconds(86399);
        withdrawalResult(oldReceipt)
                .andExpect(jsonPath("$.data.status").value("RESTORED"))
                .andExpect(jsonPath("$.data.rejectCategory").value("REQUEST_IN_PROGRESS"));
        submitWithdrawal(oldReceipt)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.withdrawalRequestId").value(old.withdrawalRequestId()))
                .andExpect(jsonPath("$.data.status").value("RESTORED"))
                .andExpect(jsonPath("$.data.rejectCategory").value("REQUEST_IN_PROGRESS"));

        now = now.plusSeconds(1);
        withdrawalResult(oldReceipt)
                .andExpect(jsonPath("$.data.status").value("EXPIRED"))
                .andExpect(jsonPath("$.data.rejectCategory").doesNotExist());
        submitWithdrawal(oldReceipt)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_WITHDRAWAL_RECEIPT_EXPIRED"))
                .andExpect(jsonPath("$.data.rejectCategory").doesNotExist());
        withdrawalResult(fresh)
                .andExpect(jsonPath("$.data.status").value("RESTORED"))
                .andExpect(jsonPath("$.data.rejectCategory").value(code));
        assertThat(count("withdrawal_request")).isEqualTo(2);
        verify(rental, times(2)).lock(anyString(), any());
        verifyNoInteractions(billing);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RENTAL_IN_PROGRESS", "FEE_PENDING"})
    @DisplayName("F-ACC-09·26 S3 E2 신규·재확인 잠금 응답의 REQUEST_IN_PROGRESS는 원복 사유로 쓰지 않는다")
    void legacyReasonInLockReply(String code) throws Exception {
        reject("REQUEST_IN_PROGRESS");
        String receipt = token();
        submitWithdrawal(receipt)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.rejectCategory").doesNotExist());
        advance();
        recheck.execute();
        withdrawalResult(receipt)
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.rejectCategory").doesNotExist());
        assertThat(count("withdrawal_request WHERE check_count=1 AND reject_reason IS NULL"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-03'")).isZero();
        assertThatThrownBy(() -> jdbc.sql("UPDATE withdrawal_request SET reject_reason='REQUEST_IN_PROGRESS'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_withdrawal_request_reason");

        reject(code);
        advance();
        recheck.execute();
        withdrawalResult(receipt)
                .andExpect(jsonPath("$.data.status").value("RESTORED"))
                .andExpect(jsonPath("$.data.rejectCategory").value(code));
        assertThat(count("outbox_event WHERE event_type='EV-ACC-03'")).isOne();
        verifyNoInteractions(billing);
    }

    @Test
    @DisplayName("F-ACC-09 E4 증표 발급 장애는 503이며 접수하지 않는다")
    void issueFailure() throws Exception {
        doThrow(new DataAccessResourceFailureException("offline")).when(time).now();
        mvc.perform(post("/me/account/withdrawal-receipts")
                        .with(fromGateway()
                                .user(UserRole.CITIZEN, "alice")
                                .header("X-Session-ID", "alice-session")
                                .header("X-Session-Version", "1")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        assertThat(count("withdrawal_request")).isZero();
    }

    @Test
    @DisplayName("F-ACC-09 E1 기한에 도달한 소셜 증명으로 신청하지 못한다")
    void expiredSocial() {
        var social = socialProof();
        now = social.expiresAt();
        fails(
                ACC_REAUTH_PROOF_INVALID,
                () -> apply.execute(
                        user,
                        new Command(
                                token(), new Verification("SOCIAL_REAUTH", null, social.reauthProof()), true, true)));
        assertThat(count("withdrawal_request")).isZero();
    }

    @Test
    @DisplayName("F-ACC-09 탈퇴 확정과 프로필 파기 뒤에만 인증 본문을 지우고 당일 발급 한도를 보존한다")
    void challengeQuota() {
        jdbc.sql("""
            INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,credential_version,
                binding_hash,message_cipher,created_at,expires_at)
            VALUES ('old-id',?,1,'RESET','alice',1,'binding',decode('01'||repeat('ee',50),'hex'),now(),now()+interval '5 minutes')
            """).param(AccountInputs.digest("alice")).update();
        assertThatThrownBy(() ->
                        jdbc.sql("UPDATE phone_challenge SET account_id=NULL").update())
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.sql("""
            INSERT INTO security_ticket(ticket_hash,stage,purpose,account_id,credential_version,session_id,expires_at)
            VALUES ('security','REAUTH','CHANGE','alice',1,'alice-session',now()+interval '10 minutes')
            """).update();
        assertThat(apply.execute(user, command(token())).status()).isEqualTo("CONFIRMED");
        assertThat(count("security_ticket")).isZero();
        assertThat(count("""
            phone_challenge WHERE purpose='RESET' AND account_id IS NULL AND credential_version IS NULL
              AND binding_hash='' AND challenge_id<>'old-id' AND message_cipher IS NULL AND invalidated_at IS NOT NULL
            """)).isOne();
        assertThat(text("SELECT phone_key FROM phone_challenge")).isEqualTo(AccountInputs.digest("alice"));
    }

    @Test
    @Sql("/sql/migration/registrations.sql")
    @DisplayName("F-ACC-09·29 E4 탈퇴 중 등록이 보류된 미연결 요청은 대조가 일치한 원천만 종료·통지한다")
    void heldReceipts() {
        jdbc.sql(
                        "UPDATE citizen_profile SET identity_key=repeat('e',64),identity_key_version=1,identity_key_source='PHONE_NAME' WHERE account_id='alice'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key)
            VALUES ('held','001','SYS',?),('other','001','SYS',repeat('b',64))
            """)
                .param(personal.digest("migration", 1, "SOURCE", "001", "SYS", "legacy-id"))
                .update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
            SELECT '001',source_id,'001',?,1,CASE WHEN source_id='held' THEN repeat('e',64) ELSE repeat('f',64) END,1,'CLEAR',repeat('d',64)
            FROM migration_source WHERE source_id IN ('held','other')
            """).param(AccountInputs.digest("alice")).update();
        unavailable();
        var pending = apply.execute(user, command(token()));
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result,first_reason)
            SELECT 'request-'||source_id,'001','batch',source_id,'001',?,'HELD','WITHDRAWING'
            FROM migration_source WHERE source_id IN ('held','other')
            """).param(AccountInputs.digest("ref")).update();
        doReturn(lockedRental()).when(rental).lock(anyString(), any());
        advance();
        recheck.execute();
        assertThat(text("SELECT withdrawal_id FROM migration_request WHERE request_id='request-held'"))
                .isEqualTo(pending.withdrawalRequestId());
        assertThat(count("migration_source WHERE is_closed AND source_id='held'"))
                .isOne();
        assertThat(count("migration_match WHERE source_id='held'")).isZero();
        assertThat(count("migration_match WHERE source_id='other'")).isOne();
        var member = new RegisterMigration.Member("request-held", "SYS", "legacy-id", null, "ref", null);
        var request = new RegisterMigration.Command("ORG", "legacy", "001", now, "1", "batch", List.of(member));
        var key = IdempotencyKey.of(
                UUID.randomUUID().toString(),
                new RequestActor(RequestActor.Type.SERVICE, "001.integration"),
                new TenantId("001"),
                Map.of());
        var repeated = register.execute(key, request).outcomes().getFirst();
        assertThat(repeated.result()).isEqualTo("CLOSED");
        assertThat(repeated.reason()).isEqualTo("WITHDRAWN");
        assertThat(repeated.userId()).isNull();
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-04' AND tenant_id='001' AND payload->'accountRequestIds'=jsonb_build_array('request-held')"))
                .isOne();
    }

    private CompleteSocialAuthorization.Proof socialProof() {
        when(provider.authorizeUrl(anyString(), anyString())).thenReturn("https://example.invalid");
        when(provider.subject(anyString(), anyString(), anyString())).thenReturn("member");
        var link = start.execute(LINK, "KAKAO", user).authorizationId();
        finish.execute(LINK, new CompleteSocialAuthorization.Command(link, "code", null), user);
        var state = start.execute(WITHDRAWAL, "KAKAO", user).authorizationId();
        var social = (CompleteSocialAuthorization.Proof)
                finish.execute(WITHDRAWAL, new CompleteSocialAuthorization.Command(state, "code", null), user);
        return social;
    }

    @Test
    @DisplayName("F-ACC-09 A1·E2 같은 증표로 동시에 접수해도 소셜 증명을 한 번만 소비하고 응답 유실 뒤 같은 번호를 준다")
    void concurrentSocial() {
        var social = socialProof();
        var token = token();
        var cmd = new Command(token, new Verification("SOCIAL_REAUTH", null, social.reauthProof()), true, true);
        reject("FEE_PENDING");
        var pair = ConcurrentCalls.twice(() -> apply.execute(user, cmd));
        assertThat(pair).allSatisfy(o -> assertThat(o.error()).isNull());
        var id = pair.getFirst().value().withdrawalRequestId();
        assertThat(pair.getLast().value().withdrawalRequestId()).isEqualTo(id);
        verify(consume).execute(user, social.reauthProof());
        verify(rental).lock(anyString(), any());
        assertThat(apply.execute(user, new Command(token, null, null, null)).withdrawalRequestId())
                .isEqualTo(id);
        assertThat(count("withdrawal_request")).isOne();
        fails(
                ACC_REAUTH_PROOF_INVALID,
                () -> apply.execute(user, new Command(token(), cmd.verification(), true, true)));
    }

    @Test
    @DisplayName("F-ACC-09 P1·F-ACC-26 기본 Rental 무응답 뒤 두 작업기가 동시에 회수해도 최초 시각과 번호로 한 번만 확정한다")
    void retry() {
        unavailable();
        String second = token();
        String token = token();
        var accepted = apply.execute(user, command(token));
        assertThat(accepted.status()).isEqualTo("PENDING");
        assertThat(find.execute(token)).isEqualTo(new FindWithdrawalResult.Result("PENDING", null, false));
        fails(ACC_ACCOUNT_NOT_ACTIVE, () -> issue.execute(user));
        fails(ACC_ACCOUNT_NOT_ACTIVE, () -> apply.execute(user, command(second)));
        assertThat(text("SELECT status FROM account")).isEqualTo("WITHDRAWING");
        verifyNoInteractions(billing);
        doReturn(lockedRental()).when(rental).lock(anyString(), any());
        now = now.plusSeconds(127);
        recheck.execute();
        verify(rental).lock(anyString(), any());
        now = now.plusSeconds(1);
        assertThat(ConcurrentCalls.twice(() -> {
                    recheck.execute();
                    return true;
                }))
                .allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(find.execute(token).status()).isEqualTo("CONFIRMED");
        assertThat(count("""
            outbox_event WHERE event_type='EV-ACC-06' AND payload->>'action'='WITHDRAWAL_CONFIRMED'
              AND payload->>'actorType'='SYSTEM' AND payload->>'actorId'='central.account'
              AND payload->>'targetAccountId'='alice' AND payload->>'actorRole' IS NULL
            """)).isOne();
        String id = accepted.withdrawalRequestId();
        verify(rental, times(2))
                .lock("alice:" + id, new RentalWithdrawalClient.Request("alice", id, accepted.acceptedAt()));
        verify(billing).lock("alice:" + id, new BillingWithdrawalClient.Request("alice", id, accepted.acceptedAt()));
        assertThat(count("outbox_event WHERE event_type='EV-ACC-04'")).isOne();
        assertThat(count("withdrawal_request WHERE check_count=1 AND next_check_at IS NULL"))
                .isOne();
    }

    @ParameterizedTest
    @CsvSource({"CONFIRMED,EV-ACC-04", "RESTORED,EV-ACC-03"})
    @DisplayName("F-ACC-26 4단계 자동 재전송 적용 전에는 두 작업기가 실행돼도 완료 건을 재판정하거나 통지를 추가하지 않는다")
    void completedWithdrawal(String status, String type) {
        if (status.equals("RESTORED")) reject("FEE_PENDING");
        var result = apply.execute(user, command(token()));
        assertThat(result.status()).isEqualTo(status);
        String decision = """
                SELECT jsonb_build_array(withdrawal_id, account_id, status, confirmed_at, reject_reason,
                    rental_lock, billing_lock, check_count, next_check_at) FROM withdrawal_request
                """;
        String notice = "SELECT to_jsonb(e) FROM outbox_event e WHERE event_type IN ('EV-ACC-03','EV-ACC-04')";
        var original = text(decision);
        assertThat(jdbc.sql("""
                UPDATE outbox_event SET status='SENT',sent_at=occurred_at,next_attempt_at=NULL,attempt_count=1
                WHERE event_type=? AND payload->>'withdrawalRequestId'=?
                """).params(type, result.withdrawalRequestId()).update())
                .isOne();
        var sent = text(notice);
        clearInvocations(rental, billing);

        assertThat(replaySettings.captureEnabled()).isFalse();
        assertThat(replaySettings.dispatchEnabled()).isFalse();
        assertThat(count("withdrawal_result_replay")).isZero();
        assertThat(count("withdrawal_replay_region")).isZero();
        doReturn(true).when(replaySettings).dispatchEnabled();
        now = now.plusSeconds(600);
        assertThat(ConcurrentCalls.twice(() -> {
                    recheck.execute();
                    return true;
                }))
                .allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        now = now.plusSeconds(3000);
        recheck.execute();
        verifyNoInteractions(rental, billing);
        assertThat(text(decision)).isEqualTo(original);
        assertThat(count("manual_check")).isZero();
        assertThat(count("withdrawal_replay")).isZero();
        assertThat(jdbc.sql(notice).query(String.class).list()).containsExactly(sent);
    }

    @ParameterizedTest
    @CsvSource({"CONFIRMED,EV-ACC-04", "RESTORED,EV-ACC-03"})
    @DisplayName("F-ACC-09·26 D-ACC-38 최초 결과와 발생 시각을 보존하고 두 작업기가 9회만 새 번호로 통지한다")
    void replayCompleted(String status, String type) {
        doReturn(true).when(replaySettings).captureEnabled();
        if (status.equals("RESTORED")) reject("FEE_PENDING");
        var result = apply.execute(user, command(token()));
        assertThat(result.status()).isEqualTo(status);
        var original = text("SELECT to_jsonb(w) FROM withdrawal_request w");
        var completed = now;
        clearInvocations(rental, billing);
        now = completed.plusSeconds(600);
        recheck.execute();
        assertThat(count("withdrawal_result_replay WHERE last_round=0")).isOne();
        doReturn(true).when(replaySettings).dispatchEnabled();
        for (int round = 1; round <= 9; round++) {
            var due = round == 1
                    ? completed.plusSeconds(600)
                    : completed.plusSeconds(3600).plus(Duration.ofDays(round - 2L));
            now = due.minusMillis(1);
            recheck.execute();
            assertThat(count("outbox_event WHERE event_type IN ('EV-ACC-03','EV-ACC-04')"))
                    .isEqualTo(round);
            now = due;
            assertThat(ConcurrentCalls.twice(() -> {
                        recheck.execute();
                        return true;
                    }))
                    .allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            assertThat(count("outbox_event WHERE event_type IN ('EV-ACC-03','EV-ACC-04')"))
                    .isEqualTo(round + 1);
        }
        now = now.plus(Duration.ofDays(2));
        recheck.execute();
        assertThat(count("withdrawal_result_replay WHERE last_round=9 AND next_replay_at IS NULL"))
                .isOne();
        assertThat(count("withdrawal_replay_region")).isZero();
        assertThat(count("withdrawal_replay")).isZero();
        assertThat(count("manual_check")).isZero();
        assertThat(text("SELECT to_jsonb(w) FROM withdrawal_request w")).isEqualTo(original);
        assertThat(text(
                        """
            SELECT count(DISTINCT e.event_id) FROM outbox_event e, withdrawal_result_replay r
            WHERE e.event_type=? AND r.event_type=e.event_type AND e.occurred_at=r.occurred_at
              AND e.payload=r.payload AND e.message_key='alice' AND e.tenant_id IS NULL
              AND e.schema_version=1 AND e.topic=?
            """,
                        type,
                        status.equals("RESTORED")
                                ? "central.account.withdrawal-canceled"
                                : "central.account.withdrawal-confirmed"))
                .isEqualTo("10");
        verifyNoInteractions(rental, billing);
    }

    @Test
    @DisplayName("F-ACC-26 E1 Billing NOT_LOCKED 10회 뒤 미확정 건과 ROOT 경보를 한 번만 함께 기록한다")
    void exhausted() {
        doReturn(ApiResponse.of(new BillingWithdrawalClient.Reply("NOT_LOCKED", "CANCELED", null, List.of())))
                .when(billing)
                .lock(anyString(), any());
        var accepted = apply.execute(user, command(token()));
        assertThat(accepted.status()).isEqualTo("PENDING");
        for (int round = 1; round <= 10; round++) {
            var before = now;
            advance();
            assertThat(Duration.between(before, now).toSeconds()).isEqualTo(round == 1 ? 128 : round == 2 ? 300 : 900);
            assertThat(count("manual_check")).isZero();
            recheck.execute();
        }
        now = now.plusSeconds(3600);
        recheck.execute();
        verify(billing, times(11)).lock(anyString(), any());
        assertThat(
                        count(
                                "withdrawal_request WHERE check_count=10 AND status='PENDING' AND manual_at IS NOT NULL AND next_check_at IS NULL"))
                .isOne();
        assertThat(count("manual_check WHERE kind='WITHDRAWAL_UNRESOLVED' AND status='OPEN' AND assignee_id IS NULL"))
                .isOne();
        assertThat(count("""
             outbox_event e JOIN withdrawal_request w ON e.event_id=w.alert_event_id
             WHERE e.event_type='EV-COM-01' AND e.message_key=w.withdrawal_id AND e.payload->>'target'='ROOT'
              AND e.payload->>'alertType'='ACC_WITHDRAWAL_UNRESOLVED' AND e.payload->'params'->>'billingLock'='UNKNOWN'
             """)).isOne();
    }

    @Test
    @DisplayName("F-ACC-09 P1 첫 8초를 넘긴 늦은 승인과 F-ACC-26 재시작 뒤 기한을 넘긴 선점은 확정하지 않는다")
    void expiredClaims() {
        doAnswer(i -> {
                    now = now.plusSeconds(8);
                    return lockedRental();
                })
                .when(rental)
                .lock(anyString(), any());
        String token = token();
        assertThat(apply.execute(user, command(token)).status()).isEqualTo("PENDING");
        advance();
        recheck.execute();
        assertThat(count("withdrawal_attempt WHERE result='EXPIRED'")).isOne();
        recheck.execute();
        assertThat(count("withdrawal_attempt WHERE result='EXPIRED'")).isEqualTo(2);
        verifyNoInteractions(billing);
        advance();
        reject("FEE_PENDING");
        recheck.execute();
        assertThat(find.execute(token).status()).isEqualTo("RESTORED");
        assertThat(count("outbox_event WHERE event_type='EV-ACC-03'")).isOne();
    }

    @Test
    @Sql("/sql/migration/registrations.sql")
    @DisplayName("F-ACC-09·26 D-ACC-51 확정 롤백 뒤 재시작해도 최초 확정 원본과 지자체마다 해당 요청만 한 번 기록한다")
    void regions() {
        doReturn(true).when(replaySettings).captureEnabled();
        doReturn(true).when(replaySettings).dispatchEnabled();
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '1 year'")
                .update();
        jdbc.sql(
                        "UPDATE migration_agency g SET retention_until=f.service_opened_at + interval '3 years' FROM tenant_followup f WHERE f.tenant_id=g.tenant_id")
                .update();
        var migrated = member("pending");
        jdbc.sql("""
            UPDATE account SET status='ACTIVE',login_id='firstuser',password_hash='$argon2id$v=19$fixture',
              joined_at=clock_timestamp(),session_version=1 WHERE account_id='pending'
            """).update();
        session(migrated);
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
            VALUES ('extra','001','batch','001','001',repeat('d',64),'LINKED')
            """).update();
        doThrow(new IllegalStateException("fixture"))
                .doCallRealMethod()
                .when(audit)
                .changed(eq("WITHDRAWAL_CONFIRMED"), anyString(), anyString(), anyString(), isNull(), any());
        String token = issue.execute(migrated).receipt();
        var accepted = apply.execute(migrated, command(token));
        assertThat(accepted.status()).isEqualTo("PENDING");
        assertThat(count("migration_request WHERE status='REGISTERED' AND withdrawal_id IS NULL"))
                .isEqualTo(2);
        assertThat(count("outbox_event WHERE event_type IN ('EV-ACC-02','EV-ACC-04')"))
                .isZero();
        assertThat(count("citizen_profile WHERE account_id='pending'")).isOne();
        assertThat(count("withdrawal_result_replay")).isZero();
        assertThat(count("withdrawal_replay_region")).isZero();
        advance();
        recheck.execute();
        assertThat(find.execute(token).status()).isEqualTo("CONFIRMED");
        assertThat(count(
                        "migration_request WHERE account_id IS NULL AND status='CLOSED' AND withdrawal_id IS NOT NULL"))
                .isEqualTo(2);
        assertThat(count("migration_match")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-04'")).isEqualTo(3);
        assertThat(count("""
            outbox_event e JOIN withdrawal_request w ON e.payload->>'withdrawalRequestId'=w.withdrawal_id
             WHERE e.event_type='EV-ACC-04' AND e.payload->>'userId'='pending'
              AND (e.payload->>'confirmedAt')::timestamptz=w.confirmed_at AND e.occurred_at=w.confirmed_at
            """)).isEqualTo(3);
        assertThat(count("""
            outbox_event WHERE event_type='EV-ACC-04' AND tenant_id IS NOT NULL
            AND topic='central.account.withdrawal-confirmed-region-'||tenant_id
            AND payload->'accountRequestIds'=CASE WHEN tenant_id='001' THEN jsonb_build_array('001','extra') ELSE jsonb_build_array('002') END
            """)).isEqualTo(2);
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-04' AND tenant_id IS NULL AND NOT jsonb_exists(payload,'accountRequestIds')"))
                .isOne();
        assertThat(count("withdrawal_replay_region")).isEqualTo(2);
        String contents = """
                SELECT jsonb_agg(jsonb_build_array(event_type,topic,message_key,tenant_id,payload,occurred_at,schema_version)
                    ORDER BY topic) FROM outbox_event WHERE event_type IN ('EV-ACC-03','EV-ACC-04')
                """;
        var first = text(contents);
        var originalIds = jdbc.sql("SELECT event_id FROM outbox_event WHERE event_type='EV-ACC-04'")
                .query(UUID.class)
                .list();
        // 발송 완료 행이 정리되고 원천 조회 결과가 달라져도 최초 대상과 내용만 쓴다.
        jdbc.sql("DELETE FROM outbox_event WHERE event_type='EV-ACC-04'").update();
        jdbc.sql("DELETE FROM migration_receipt WHERE request_id='extra' AND tenant_id='001'")
                .update();
        assertThat(count("withdrawal_region_refs WHERE 'extra'=ANY(account_request_ids)"))
                .isZero();
        now = now.plus(Duration.ofDays(3)).plusSeconds(3600);
        clearInvocations(rental, billing);
        doThrow(new IllegalStateException("fixture"))
                .when(outbox)
                .add(argThat(event -> event.topic().equals("withdrawal-confirmed-region-002")));
        recheck.execute();
        assertThat(count("withdrawal_result_replay WHERE last_round=0")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-04'")).isZero();
        reset(outbox);
        recheck.execute();
        recheck.execute();
        assertThat(count("withdrawal_result_replay WHERE last_round=5")).isOne();
        assertThat(text(contents)).isEqualTo(first);
        assertThat(jdbc.sql("SELECT event_id FROM outbox_event WHERE event_type='EV-ACC-04'")
                        .query(UUID.class)
                        .list())
                .hasSize(3)
                .doesNotContainAnyElementsOf(originalIds);
        verifyNoInteractions(rental, billing);
    }
}
