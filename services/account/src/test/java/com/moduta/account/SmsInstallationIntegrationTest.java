package com.moduta.account;

import static com.moduta.account.SmsInstallationProofProposalTest.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.signup.*;
import com.moduta.account.domain.RecoveryCodes;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.security.KeyPair;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.ResultActions;

/** F-ACC-06 시민 비밀번호 재설정·F-ACC-36 시민 아이디 찾기·F-ACC-33 시민 계정 복구. 두 설치와 PostgreSQL로 검증한다. */
@IntegrationTest
@SpringBootTest(properties = "moduta.account.sms-installation.enabled=true")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
@Sql("/sql/migration/registrations.sql")
class SmsInstallationIntegrationTest extends CitizenPhoneSupport {
    private static final String RESET = "/account/password-resets";
    private static final String LOOKUP = "/account/login-id-lookups";
    private static final String START = "/account/phone-verifications";
    private static final String CHECK = START + "/checks";
    private static final String RECOVER = "/account/recoveries";
    private static final String KEY = "X-Installation-Key";
    private static final String NONCE = "X-Installation-Nonce";
    private static final String SIGNATURE = "X-Installation-Signature";

    @Autowired
    RecoveryCodes codes;

    @Autowired
    org.springframework.transaction.support.TransactionTemplate tx;

    @MockitoSpyBean
    SessionReplica replica;

    private final String flow = uuid();
    private final String next = "Next!4a" + uuid();
    private KeyPair app;
    private KeyPair other;
    private String publicKey;

    @BeforeEach
    void install() throws Exception {
        app = newInstallation();
        other = newInstallation();
        publicKey = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(app.getPublic().getEncoded());
    }

    private static String uuid() {
        return UUID.randomUUID().toString();
    }

    private String issue(String path, Object body) throws Exception {
        var response = mvc.perform(post(path)
                        .with(fromGateway())
                        .header(KEY, publicKey)
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        var issued = json.readTree(response.getContentAsByteArray()).path("data");
        assertThat(issued.size()).isEqualTo(5);
        return issued.path("verificationId").asString();
    }

    private Request input(String purpose, String api, String id, Object body) {
        return new Request(
                purpose,
                api,
                id,
                purpose.equals("RECOVERY") ? flow : id,
                json.writeValueAsString(body),
                api.equals("API-ACC-83") ? "retry-1" : "");
    }

    private ResultActions submit(String path, Request request, Proof proof) throws Exception {
        var call =
                post(path).with(fromGateway()).contentType("application/json").content(request.body());
        if (!request.key().isEmpty()) call.header("Idempotency-Key", request.key());
        if (proof != null) call.header(NONCE, proof.nonce()).header(SIGNATURE, proof.signature());
        return mvc.perform(call);
    }

    private void denied(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    private void unused() {
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL OR invalidated_at IS NOT NULL OR attempt_count<>0"))
                .isZero();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("account WHERE account_id='alice' AND credential_version=1"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {OLD, NEW})
    @DisplayName("R-ACC-04·12 API-ACC-13·81 가입 여부와 관계없이 키 누락·오류와 다른 설치를 거절하고 원래 설치로 재확인한다")
    void sameResponses(String phone) throws Exception {
        var body = Map.of("phone", phone);
        request(RESET + "/challenges", body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        mvc.perform(post(RESET + "/challenges")
                        .with(fromGateway())
                        .header(KEY, "invalid")
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        assertThat(count("phone_challenge")).isZero();
        String id = issue(RESET + "/challenges", body);
        var check = input("RESET", "API-ACC-81", id, Map.of("verificationId", id));
        denied(submit(CHECK, check, null));
        denied(submit(CHECK, check, sign(other, check, uuid())));
        denied(submit(CHECK, check, new Proof(uuid(), "truncated")));
        denied(submit(CHECK, check, sign(app, new Request("FIND_ID", check.api(), id, id, check.body(), ""), uuid())));
        verifyNoInteractions(octomo);
        assertThat(count("phone_challenge WHERE installation_cipher IS NOT NULL AND installation_nonces IS NULL"))
                .isOne();
        assertThatThrownBy(() -> jdbc.sql("UPDATE phone_challenge SET installation_cipher=NULL")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        when(octomo.arrived(eq(phone), anyString())).thenReturn(false, true);
        var first = sign(app, check, uuid());
        submit(CHECK, check, first).andExpect(jsonPath("$.data.result").value("PENDING"));
        denied(submit(CHECK, check, first));
        submit(CHECK, check, sign(app, check, uuid()))
                .andExpect(jsonPath("$.data.result").value("VERIFIED"));
        denied(submit(CHECK, check, sign(other, check, uuid())));
        verify(octomo, times(2)).arrived(eq(phone), anyString());
        unused();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-ACC-06 API-ACC-14 확인 서명·변조·키 분실로 소비할 수 없고 같은 서명 동시 요청 중 하나만 재설정한다")
    void reset(CapturedOutput output) throws Exception {
        var id = issue(RESET + "/challenges", Map.of("phone", OLD));
        var check = input("RESET", "API-ACC-81", id, Map.of("verificationId", id));
        when(octomo.arrived(eq(OLD), anyString())).thenReturn(true);
        var checked = sign(app, check, uuid());
        submit(CHECK, check, checked).andExpect(jsonPath("$.data.result").value("VERIFIED"));
        var reset = input("RESET", "API-ACC-14", id, new ResetCitizenPassword.Command(OLD, id, NAME, BIRTH, next));
        denied(submit(RESET, reset, null));
        denied(submit(RESET, reset, sign(other, reset, uuid())));
        denied(submit(RESET, reset, sign(app, reset, checked.nonce())));
        denied(submit(RESET, reset, sign(app, new Request("RESET", check.api(), id, id, reset.body(), ""), uuid())));
        var proof = sign(app, reset, uuid());
        denied(submit(RESET, new Request("RESET", reset.api(), id, id, reset.body() + " ", ""), proof));
        unused();
        var results = ConcurrentCalls.twice(
                () -> submit(RESET, reset, proof).andReturn().getResponse().getStatus());
        assertThat(results).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(200, 400);
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL AND jsonb_array_length(installation_nonces)=2"))
                .isOne();
        assertThat(count("account WHERE account_id='alice' AND credential_version=2"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-11'")).isOne();
        denied(submit(RESET, reset, sign(app, reset, uuid())));
        submit(CHECK, check, sign(app, check, uuid()))
                .andExpect(jsonPath("$.data.result").value("CODE_UNUSABLE"));
        var events = jdbc.sql("SELECT string_agg(payload::text,' ') FROM outbox_event")
                .query(String.class)
                .single();
        assertThat(events).doesNotContain(publicKey, proof.signature(), proof.nonce(), next);
        assertThat(output.getAll()).doesNotContain(publicKey, proof.signature(), proof.nonce(), next);
    }

    @Test
    @DisplayName("F-ACC-36 API-ACC-89·81·90 같은 nonce의 동시 확인은 한 번만 조회하고 설치 불일치는 본인 대조를 남긴다")
    void lookup() throws Exception {
        var id = issue(LOOKUP + "/challenges", Map.of("phone", OLD));
        var check = input("FIND_ID", "API-ACC-81", id, Map.of("verificationId", id));
        when(octomo.arrived(eq(OLD), anyString())).thenReturn(true);
        var proof = sign(app, check, uuid());
        var results = ConcurrentCalls.twice(
                () -> submit(CHECK, check, proof).andReturn().getResponse().getStatus());
        assertThat(results).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(200, 400);
        verify(octomo).arrived(eq(OLD), anyString());
        var lookup = input("FIND_ID", "API-ACC-90", id, new FindLoginId.Command(OLD, id, NAME, BIRTH));
        denied(submit(LOOKUP, lookup, null));
        denied(submit(LOOKUP, lookup, sign(other, lookup, uuid())));
        unused();
        submit(LOOKUP, lookup, sign(app, lookup, uuid()))
                .andExpect(jsonPath("$.data.loginId").value("alice"));
        denied(submit(LOOKUP, lookup, sign(app, lookup, uuid())));
        assertThat(count("outbox_event WHERE event_type='EV-ACC-06'")).isOne();
    }

    @Test
    @DisplayName("F-ACC-36 E2 API-ACC-90 기존 키 없는 건·만료·없는 요청·본인 불일치는 같은 응답이고 유효한 설치만 소비한다")
    void sameLookupFailures() throws Exception {
        String legacy = uuid(), expired = uuid();
        jdbc.sql("""
                INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,created_at,expires_at,verified_at)
                SELECT ?,repeat('a',64),1,'FIND_ID',repeat('b',64),now(),now()+interval '5 minutes',now()
                UNION ALL SELECT ?,repeat('b',64),1,'FIND_ID',repeat('a',64),now()-interval '6 minutes',now()-interval '1 minute',now()-interval '5 minutes'
                """).params(legacy, expired).update();
        String issued = issue(LOOKUP + "/challenges", Map.of("phone", OLD));
        var check = input("FIND_ID", "API-ACC-81", issued, Map.of("verificationId", issued));
        when(octomo.arrived(eq(OLD), anyString())).thenReturn(true);
        submit(CHECK, check, sign(app, check, uuid()))
                .andExpect(jsonPath("$.data.result").value("VERIFIED"));
        for (String id : List.of(legacy, expired, uuid(), issued)) {
            var input = input("FIND_ID", "API-ACC-90", id, new FindLoginId.Command(OLD, id, "다른이름", BIRTH));
            denied(submit(LOOKUP, input, sign(app, input, uuid()))
                    .andExpect(jsonPath("$.message").value("일치하는 계정이 없습니다.")));
        }
        assertThat(jdbc.sql("SELECT challenge_id FROM phone_challenge WHERE used_at IS NOT NULL")
                        .query(String.class)
                        .list())
                .containsExactly(issued);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FIND_ID", "RESET", "RECOVERY", "CHANGE", "FIRST_LOGIN"})
    @DisplayName("F-ACC-24 API-ACC-81 만료 조회로 문자와 설치 암호문을 파기하고 외부에 조회하지 않는다")
    void expireOnRead(String purpose) throws Exception {
        String id = uuid();
        jdbc.sql("""
                INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,
                    created_at,expires_at,message_cipher,installation_cipher)
                VALUES (?,repeat('a',64),1,?,repeat('b',64),now()-interval '6 minutes',now()-interval '1 minute',
                    decode(repeat('01',40),'hex'),CASE WHEN ? IN ('FIND_ID','RESET','RECOVERY') THEN decode(repeat('01',40),'hex') END)
                """).params(id, purpose, purpose).update();
        var check = input(purpose, "API-ACC-81", id, Map.of("verificationId", id));
        denied(submit(CHECK, check, null));
        verifyNoInteractions(octomo);
        assertThat(
                        count(
                                "phone_challenge WHERE invalidated_at IS NOT NULL AND message_cipher IS NULL AND installation_cipher IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("R-ACC-04 API-ACC-83 행 잠금 대기 중 만료되면 완료 결과 재조회용 nonce도 접수하지 않는다")
    void expiredWhileWaiting() throws Exception {
        String id = uuid();
        jdbc.sql("""
                INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,
                    created_at,expires_at,verified_at,used_at,installation_cipher)
                VALUES (?,repeat('a',64),1,'RECOVERY',repeat('b',64),now()-interval '298 seconds',now()+interval '2 seconds',
                    now()-interval '2 minutes',now()-interval '1 minute',decode(repeat('01',40),'hex'))
                """).param(id).update();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var updated = tx.execute(ignored -> {
                jdbc.sql("SELECT 1 FROM phone_challenge WHERE challenge_id=? FOR UPDATE")
                        .param(id)
                        .query(Integer.class)
                        .single();
                var pending = pool.submit(() -> jdbc.sql("""
                    UPDATE phone_challenge SET installation_nonces='["synthetic"]'::jsonb
                    WHERE challenge_id=? AND expires_at>clock_timestamp()
                    """).param(id).update());
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> jdbc.sql("""
                            SELECT EXISTS (SELECT FROM pg_locks WHERE NOT granted
                                AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))
                            """).query(Boolean.class).single());
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> jdbc.sql(
                                        "SELECT expires_at<=clock_timestamp() FROM phone_challenge WHERE challenge_id=?")
                                .param(id)
                                .query(Boolean.class)
                                .single());
                return pending;
            });
            assertThat(updated.get(10, TimeUnit.SECONDS)).isZero();
        }
        assertThat(count("phone_challenge WHERE installation_nonces IS NOT NULL"))
                .isZero();
    }

    @Test
    @DisplayName("F-ACC-33 API-ACC-80·81·83 복구 UUID만으로는 승인되지 않고 장애·완료 후에도 같은 설치의 새 서명이 필요하다")
    void recovery() throws Exception {
        var id = issue(START, new StartPhoneVerification.Command(NEW, "RECOVERY", flow, flow));
        var check = input("RECOVERY", "API-ACC-81", id, Map.of("verificationId", id, "flowId", flow));
        denied(submit(CHECK, check, sign(other, check, uuid())));
        denied(submit(CHECK, check, sign(app, new Request("RECOVERY", check.api(), id, id, check.body(), ""), uuid())));
        when(octomo.arrived(eq(NEW), anyString())).thenReturn(true);
        submit(CHECK, check, sign(app, check, uuid()))
                .andExpect(jsonPath("$.data.result").value("VERIFIED"));
        var command = new RecoverCitizenAccount.Command(OLD, NEW, id, null, codes.issue("alice"), null, next);
        var recovery = input("RECOVERY", "API-ACC-83", id, command);
        denied(submit(RECOVER, recovery, null));
        denied(submit(RECOVER, recovery, sign(other, recovery, uuid())));
        var altered = new Request("RECOVERY", recovery.api(), id, flow, recovery.body(), "retry-2");
        denied(submit(RECOVER, altered, sign(app, recovery, uuid())));
        doReturn(false, false, false).doCallRealMethod().when(replica).prepare(eq("alice"), anyLong());
        var failed = sign(app, recovery, uuid());
        submit(RECOVER, recovery, failed)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));
        denied(submit(RECOVER, recovery, failed));
        unused();
        assertThat(count("recovery_code WHERE code_hash IS NOT NULL")).isOne();
        var success = sign(app, recovery, uuid());
        submit(RECOVER, recovery, success)
                .andExpect(jsonPath("$.data.recoveryCode").isNotEmpty());
        denied(submit(RECOVER, recovery, success));
        denied(submit(RECOVER, recovery, null));
        denied(submit(RECOVER, recovery, sign(other, recovery, uuid())));
        submit(RECOVER, recovery, sign(app, recovery, uuid()))
                .andExpect(jsonPath("$.data.result").value("RECOVERED"))
                .andExpect(jsonPath("$.data.recoveryCode").doesNotExist());
        assertThat(count("outbox_event WHERE event_type='EV-ACC-11'")).isOne();
    }
}
