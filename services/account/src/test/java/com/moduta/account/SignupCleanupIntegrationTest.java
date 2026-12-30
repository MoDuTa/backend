package com.moduta.account;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.account.application.signup.ExpireSignups;
import com.moduta.account.application.signup.SignupCitizen;
import com.moduta.account.domain.AccountInputs;
import com.moduta.account.domain.PersonalData;
import com.moduta.account.infra.client.PolicyClient;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** F-ACC-24 미완료 가입·만료 자료 정리 1단계와 E1·E2 */
@IntegrationTest
@SpringBootTest
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
class SignupCleanupIntegrationTest {
    private static final Instant HOUR = Instant.now().truncatedTo(ChronoUnit.HOURS);
    private static final Instant BOUNDARY = HOUR.minus(24, ChronoUnit.HOURS);

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ExpireSignups expire;

    @Autowired
    SignupCitizen signup;

    @Autowired
    PersonalData data;

    @MockitoBean
    PolicyClient policy;

    @MockitoSpyBean
    Clock clock;

    @MockitoSpyBean
    Outbox outbox;

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        CitizenSignupIntegrationTest.keys(registry);
    }

    @BeforeEach
    void setup() {
        doReturn(HOUR.plusSeconds(15)).when(clock).instant();
    }

    private SignupCitizen.Command command(int number, String login) {
        String phone = "0100000000" + number;
        String proof = UUID.randomUUID().toString();
        String hash = AccountInputs.digest(proof);
        String flow = UUID.randomUUID().toString();
        jdbc.sql("""
                INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,identity_cipher,flow_id,expires_at)
                VALUES (?,'PHONE','ISSUED',?,?,?,?)
                """)
                .params(
                        hash,
                        data.digest("phone", 1, phone),
                        data.seal("signup_proof", hash, "identity_cipher", "1"),
                        flow,
                        Timestamp.from(HOUR.plusSeconds(1800)))
                .update();
        return new SignupCitizen.Command(
                proof,
                phone,
                login,
                "Test!1x" + UUID.randomUUID(),
                "테스트",
                "2000-02-29",
                new SignupCitizen.Consent(
                        "PHONE", flow, "show", List.of(new PolicyClient.Choice("version", "TERMS_OF_SERVICE", true))));
    }

    private record Pending(SignupCitizen.Command command, String id, String request) {}

    private Pending pending(int number, Instant created) {
        var command = command(number, "demo00" + number);
        doThrow(RemoteCallException.noResponse("policy", new java.io.IOException()))
                .doAnswer(i -> {
                    PolicyClient.Request req = i.getArgument(0);
                    return ApiResponse.of(
                            new PolicyClient.Recorded(req.signupRequestId(), req.accountId(), "RECORDED", HOUR));
                })
                .when(policy)
                .record(any());
        var result = signup.execute(command);
        assertThat(result.result()).isEqualTo("PENDING");
        var request = Objects.requireNonNull(result.signupRequestId());
        var id = jdbc.sql("""
                UPDATE account SET created_at=? WHERE account_id=(
                    SELECT account_id FROM signup_proof WHERE signup_request_id=?)
                RETURNING account_id
                """)
                .params(Timestamp.from(created), request)
                .query(String.class)
                .single();
        return new Pending(command, id, request);
    }

    private int count(String from, Object... params) {
        return jdbc.sql("SELECT count(*) FROM " + from)
                .params(params)
                .query(Integer.class)
                .single();
    }

    private void assertRun(Instant hour, int remaining, boolean done) {
        assertThat(count("""
                cleanup_run WHERE scope_code='SIGNUP' AND cutoff_at=? AND remaining_count=?
                  AND (completed_at IS NOT NULL)=?
                """, Timestamp.from(hour), remaining, done)).isOne();
    }

    private void assertCleaned(Pending p, String reason) {
        assertThat(count("account WHERE account_id=?", p.id())).isZero();
        assertThat(count("citizen_profile WHERE account_id=?", p.id())).isZero();
        assertThat(count("""
                signup_proof WHERE signup_request_id=? AND status='INVALID' AND account_id IS NULL
                  AND input_hash IS NULL AND selection IS NULL AND pending_cipher IS NULL
                  AND identity_cipher IS NULL AND subject_key=''
                """, p.request())).isOne();
        assertThat(count("""
                outbox_event WHERE event_type='EV-ACC-01' AND message_key=? AND tenant_id IS NULL
                  AND payload->>'userId'=? AND payload->>'signupRequestId'=? AND payload->>'flowType'='PHONE'
                  AND payload->>'reason'=?
                """, p.request(), p.id(), p.request(), reason)).isOne();
    }

    @Test
    @DisplayName("F-ACC-24 1단계 정각에 생성 후 24시간이 된 건부터 정리하고 정상·번호 분리·첫 로그인 전 계정은 보존한다")
    void boundaryAndExclusions() {
        var older = pending(1, BOUNDARY.minus(1, ChronoUnit.MICROS));
        var exact = pending(2, BOUNDARY);
        var younger = pending(3, BOUNDARY.plus(1, ChronoUnit.MICROS));
        jdbc.sql("UPDATE signup_proof SET expires_at=? WHERE signup_request_id=?")
                .params(Timestamp.from(BOUNDARY), younger.request())
                .update();
        var active = signup.execute(command(4, "demo004"));
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash)
                VALUES ('detached','CITIZEN','ACTIVE','demo005','$argon2id$v=19$fixture'),
                       ('first','CITIZEN','FIRST_LOGIN',NULL,NULL)
                """).update();
        jdbc.sql(
                        "INSERT INTO citizen_profile(account_id,role_code,phone_detached_at,name_cipher) VALUES ('detached','CITIZEN',now(),?)")
                .param(data.seal("citizen_profile", "detached", "name_cipher", "테스트"))
                .update();
        jdbc.sql("UPDATE account SET created_at=? WHERE status<>'JOINING'")
                .param(Timestamp.from(BOUNDARY))
                .update();

        expire.execute();

        assertCleaned(older, "CLEANUP");
        assertCleaned(exact, "CLEANUP");
        assertThat(count("account WHERE status='JOINING' AND account_id=?", younger.id()))
                .isOne();
        assertThat(count("signup_proof WHERE status='IN_USE' AND signup_request_id=?", younger.request()))
                .isOne();
        assertThat(count("account WHERE status='ACTIVE' AND account_id IN ('detached',?)", active.userId()))
                .isEqualTo(2);
        assertThat(count("signup_proof WHERE status='USED' AND account_id=?", active.userId()))
                .isOne();
        assertThat(count("account WHERE status='FIRST_LOGIN' AND account_id='first'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-01'")).isEqualTo(2);
        assertRun(HOUR, 0, true);
    }

    @Test
    @DisplayName("F-ACC-24 E1 가입 완료 거래가 아직 잠근 계정은 보류하고 커밋 후 재대조해 보존한다")
    void completionWins() {
        var p = pending(1, BOUNDARY);
        doAnswer(i -> {
                    CompletableFuture.runAsync(expire::execute).get(10, TimeUnit.SECONDS);
                    assertRun(HOUR, 1, false);
                    return i.callRealMethod();
                })
                .when(outbox)
                .add(argThat(e -> "EV-ACC-06".equals(e.type().code())));

        assertThat(signup.execute(p.command()).result()).isEqualTo("COMPLETED");
        assertRun(HOUR, 1, false);
        expire.execute();
        assertRun(HOUR, 0, true);
        assertThat(count("account WHERE account_id=? AND status='ACTIVE'", p.id()))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-01'")).isZero();
    }

    @Test
    @DisplayName("F-ACC-24 E1·F-ACC-01 A1 같은 번호 재가입과 정각 정리가 경합해도 기존 신청만 한 번 정리한다")
    void replacement() {
        var old = pending(1, BOUNDARY);
        var next = command(1, "next001");
        var outcomes = ConcurrentCalls.together(() -> signup.execute(next).result(), () -> {
            expire.execute();
            return "done";
        });
        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(outcomes.getFirst().value()).isEqualTo("COMPLETED");
        expire.execute();
        var reason = jdbc.sql("SELECT payload->>'reason' FROM outbox_event WHERE event_type='EV-ACC-01'")
                .query(String.class)
                .single();
        assertThat(reason).isIn("CLEANUP", "STALE");
        assertCleaned(old, reason);
        assertThat(count("account WHERE status='ACTIVE' AND login_id='next001'"))
                .isOne();
        assertRun(HOUR, 0, true);
    }

    @Test
    @DisplayName("F-ACC-24 E2 아웃박스 저장 직후 실패한 건만 되돌리고 다음 정각에 두 회차를 중복 없이 마친다")
    void rollbackAndRecovery() {
        var failed = pending(1, BOUNDARY);
        var other = pending(2, BOUNDARY);
        var later = pending(3, BOUNDARY.plusSeconds(1));
        doAnswer(i -> {
                    i.callRealMethod();
                    throw new IllegalStateException();
                })
                .doCallRealMethod()
                .when(outbox)
                .add(argThat(e -> failed.request().equals(e.messageKey())));

        expire.execute();

        assertRun(HOUR, 1, false);
        assertCleaned(other, "CLEANUP");
        assertThat(count("""
                account a JOIN citizen_profile USING(account_id) JOIN signup_proof p USING(account_id)
                WHERE a.status='JOINING' AND p.status='IN_USE' AND p.signup_request_id=?
                  AND p.input_hash IS NOT NULL AND p.selection IS NOT NULL AND p.identity_cipher IS NOT NULL
                """, failed.request())).isOne();
        assertThat(count("outbox_event WHERE message_key=?", failed.request())).isZero();
        doReturn(HOUR.plusSeconds(3600)).when(clock).instant();
        expire.execute();
        assertRun(HOUR, 0, true);
        assertRun(HOUR.plusSeconds(3600), 0, true);
        assertCleaned(failed, "CLEANUP");
        assertCleaned(later, "CLEANUP");
        assertThat(count("outbox_event WHERE event_type='EV-ACC-01'")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-ACC-24 E2 실패 기록 전 중단 뒤 미처리 수가 0이어도 잔존 건을 찾아 두 인스턴스가 한 번만 정리한다")
    void interruptedRun() {
        var p = pending(1, BOUNDARY);
        jdbc.sql("INSERT INTO cleanup_run(run_id,scope_code,cutoff_at,remaining_count) VALUES ('auth','AUTH',?,7)")
                .param(Timestamp.from(HOUR))
                .update();
        doThrow(new AssertionError("interrupted"))
                .doCallRealMethod()
                .when(outbox)
                .add(any(OutboxEvent.class));
        assertThatThrownBy(expire::execute).isInstanceOf(AssertionError.class).hasMessage("interrupted");
        assertRun(HOUR, 1, false);
        jdbc.sql("UPDATE cleanup_run SET remaining_count=0 WHERE scope_code='SIGNUP'")
                .update();
        doReturn(HOUR.plusSeconds(3600)).when(clock).instant();
        var results = ConcurrentCalls.twice(() -> {
            expire.execute();
            return true;
        });
        assertThat(results).allSatisfy(o -> assertThat(o.error()).isNull());
        expire.execute();
        assertCleaned(p, "CLEANUP");
        assertRun(HOUR, 0, true);
        assertRun(HOUR.plusSeconds(3600), 0, true);
        assertThat(count("cleanup_run WHERE scope_code='SIGNUP'")).isEqualTo(2);
        assertThat(
                        count(
                                "cleanup_run WHERE run_id='auth' AND scope_code='AUTH' AND remaining_count=7 AND completed_at IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-24 E2 다음 회차에 새로 도래한 건이 실패해도 이전 회차는 원래 기준 시각으로 완료한다")
    void distinctCutoffs() {
        var old = pending(1, BOUNDARY);
        var later = pending(2, BOUNDARY.plusSeconds(1));
        doThrow(new IllegalStateException())
                .doCallRealMethod()
                .when(outbox)
                .add(argThat(e -> old.request().equals(e.messageKey())));
        expire.execute();
        assertRun(HOUR, 1, false);

        doReturn(HOUR.plusSeconds(3600)).when(clock).instant();
        doThrow(new IllegalStateException())
                .doCallRealMethod()
                .when(outbox)
                .add(argThat(e -> later.request().equals(e.messageKey())));
        expire.execute();
        assertCleaned(old, "CLEANUP");
        assertRun(HOUR, 0, true);
        assertRun(HOUR.plusSeconds(3600), 1, false);
        expire.execute();
        assertCleaned(later, "CLEANUP");
        assertRun(HOUR.plusSeconds(3600), 0, true);
    }
}
