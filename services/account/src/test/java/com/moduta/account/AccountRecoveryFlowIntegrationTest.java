package com.moduta.account;

import static com.moduta.account.domain.AccountError.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.port.SocialProvider;
import com.moduta.account.application.session.*;
import com.moduta.account.application.signup.*;
import com.moduta.account.application.signup.RecoverCitizenAccount.Command;
import com.moduta.account.domain.*;
import com.moduta.account.infra.client.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.*;

/** F-ACC-33 시민 계정 복구. API-ACC-80·81과 API-ACC-83을 연결한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
@Sql("/sql/migration/registrations.sql")
class AccountRecoveryFlowIntegrationTest extends CitizenPhoneSupport {

    @MockitoSpyBean
    SessionReplica replica;

    @MockitoSpyBean
    RecoveryCodes codes;

    @MockitoBean
    SocialProvider provider;

    @Autowired
    StartSecurityAuthorization socialStart;

    @Autowired
    CompleteSecurityAuthorization socialFinish;

    @Autowired
    StartPasswordReset resets;

    @Autowired
    RecoverCitizenAccount recovery;

    @Autowired
    StartPhoneVerification verification;

    @Autowired
    CheckLookupPhone checks;

    private final String flow = UUID.randomUUID().toString();
    private final String next = "Next!4c" + UUID.randomUUID();

    @DynamicPropertySource
    static void socialKey(DynamicPropertyRegistry registry) {
        var key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        registry.add(
                "moduta.account.protection.social.keys.1",
                () -> Base64.getEncoder().encodeToString(key));
    }

    private String social(String purpose) {
        jdbc.sql("INSERT INTO social_link(provider,subject_key,account_id) VALUES ('KAKAO',?,'alice')")
                .param(data.digest("social", 1, "KAKAO", "member"))
                .update();
        when(provider.authorizeUrl(anyString(), anyString()))
                .thenAnswer(i -> "https://example.invalid/?state=" + i.getArgument(1, String.class));
        when(provider.subject(anyString(), anyString(), anyString())).thenReturn("member");
        var auth = socialStart.execute(new StartSecurityAuthorization.Command("KAKAO", purpose, flow));
        var state = auth.authorizationUrl().substring(auth.authorizationUrl().indexOf("state=") + 6);
        return socialFinish
                .execute(new CompleteSecurityAuthorization.Command(auth.authorizationId(), state, "member"))
                .socialProof();
    }

    private String verified(String phone, String procedure) throws Exception {
        String path = "/account/phone-verifications";
        var body = new StartPhoneVerification.Command(phone, "RECOVERY", procedure, procedure);
        var result = request(path, body).andExpect(status().isOk()).andReturn().getResponse();
        var issued = json.readTree(result.getContentAsByteArray()).path("data");
        var id = issued.path("verificationId").asString();
        when(octomo.arrived(phone, issued.path("message").asString())).thenReturn(true);
        request(path + "/checks", Map.of("verificationId", id, "flowId", procedure))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("VERIFIED"));
        return id;
    }

    private Command byCode(String number) throws Exception {
        return new Command(OLD, number, verified(number, flow), null, codes.issue("alice"), null, next);
    }

    private ResultActions recover(String key, Command input) throws Exception {
        return mvc.perform(post("/account/recoveries")
                .with(fromGateway())
                .header("Idempotency-Key", key)
                .contentType("application/json")
                .content(json.writeValueAsBytes(input)));
    }

    private void recovered(String number, String expectedPassword, boolean byCode, int regions) {
        assertThat(jdbc.sql("""
            SELECT a.password_hash FROM account a JOIN citizen_profile p USING(account_id)
            WHERE a.account_id='alice' AND a.credential_version=2 AND a.status='ACTIVE' AND a.login_id='alice'
             AND p.phone_key=? AND p.identity_key=? AND p.birth_date_key=?
            """)
                        .params(
                                phone(number),
                                data.digest("identity", 1, "PHONE_NAME", number, NAME),
                                data.digest("birth-date", 1, "PHONE_BIRTH_DATE", number, BIRTH))
                        .query(String.class)
                        .single())
                .matches(hash -> passwords.matches(expectedPassword, hash));
        assertThat(count("login_session WHERE account_id='alice'")).isZero();
        assertThat(count("session_sync WHERE account_id='alice' AND operation='END'"))
                .isOne();
        assertThat(count("recovery_code WHERE account_id='alice' AND code_hash IS NOT NULL"))
                .isOne();
        assertThat(count(
                        "recovery_code WHERE account_id='alice' AND code_hash IS NULL AND code_hash_version IS NULL AND "
                                + (byCode ? "used_at" : "revoked_at") + " IS NOT NULL"))
                .isOne();
        assertThat(count("phone_challenge WHERE purpose='RECOVERY' AND used_at IS NOT NULL"))
                .isOne();
        assertThat(count("security_ticket WHERE account_id='alice'")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-02' AND payload->>'reason'='ACCOUNT_RECOVERED'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-06' AND payload->>'action'='ACCOUNT_RECOVERED'"))
                .isOne();
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='ACCOUNT_RECOVERED'"))
                .isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12' AND payload->>'previousUserId'='pending'"))
                .isEqualTo(regions);
        assertThat(
                        count(
                                "outbox_event WHERE event_type='EV-ACC-11' AND payload->'params'->>'action'='MIGRATION_LINKED'"))
                .isEqualTo(regions > 0 ? 1 : 0);
        assertThat(count("outbox_event WHERE event_type='EV-ACC-11'")).isEqualTo(regions > 0 ? 2 : 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-33 API-ACC-80·81·83 소셜 또는 코드로 복구하고, 최초 응답만 새 코드 원문을 준다")
    void success(boolean byCode) throws Exception {
        var old = codes.issue("alice");
        var proof = social("RECOVERY");
        proof("alice", "REISSUE");
        resets.execute(OLD);
        jdbc.sql("UPDATE login_session SET refresh_hash=repeat('e',64) WHERE account_id='alice'")
                .update();
        var id = verified(PENDING, flow);
        var cmd = new Command(
                OLD,
                PENDING,
                id,
                byCode ? null : proof,
                byCode ? old : null,
                byCode ? null : password,
                byCode ? next : null);
        var first = recover("recover", cmd)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("RECOVERED"))
                .andExpect(jsonPath("$.data.isMigrationLinked").value(true))
                .andExpect(jsonPath("$.data.recoveryCode").isNotEmpty())
                .andReturn()
                .getResponse();
        var raw = json.readTree(first.getContentAsByteArray())
                .path("data")
                .path("recoveryCode")
                .asString();
        assertThat(raw).isNotEqualTo(old);
        assertThat(jdbc.sql("SELECT code_id,code_hash_version,code_hash FROM recovery_code WHERE code_hash IS NOT NULL")
                        .query((r, n) -> r.getString(3)
                                .equals(data.digest("recovery", r.getLong(2), "alice", r.getString(1), raw)))
                        .single())
                .isTrue();
        recover("recover", cmd)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isMigrationLinked").value(true))
                .andExpect(jsonPath("$.data.recoveryCode").doesNotExist());
        recover("recover", new Command(OLD, NEW, id, null, old, null, next))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_KEY_CONFLICT"));
        recover("different", cmd)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
        assertThat(checks.execute(id, flow).result()).isEqualTo("CODE_UNUSABLE");
        assertThat(count("phone_challenge WHERE purpose='RESET' AND invalidated_at IS NOT NULL"))
                .isOne();
        assertThat(count("social_link WHERE account_id='alice'")).isOne();
        assertThat(count("migration_request WHERE account_id='alice' AND first_login_event_id IS NOT NULL"))
                .isEqualTo(2);
        assertThat(count("migration_source WHERE account_id='alice'")).isEqualTo(2);
        assertThat(count("account WHERE account_id='pending'")).isZero();
        recovered(PENDING, byCode ? next : password, byCode, 2);
        String persisted = jdbc.sql("""
            SELECT string_agg(value,' ') FROM (
                SELECT to_jsonb(i)::text AS value FROM idempotency_key i
                UNION ALL SELECT payload::text FROM outbox_event
            ) all_data
            """).query(String.class).single();
        assertThat(persisted).doesNotContain(password, next, proof, old, raw, OLD, PENDING);
    }

    @Test
    @DisplayName("F-ACC-33 API-ACC-78 명단 검증 후 복구하면 종료 지역의 대조값을 파기하고 유효 지역만 이전한다")
    void recoverAfterGuidance(@Autowired TakeOverMigration takeover) throws Exception {
        endSeoul();
        var request = new TakeOverMigration.Command(
                "ORG", "batch", List.of(new TakeOverMigration.Item("001", "2026-12-28T09:00:00+09:00", "NO_RESPONSE")));
        var initial = takeover.execute("001", request);
        assertThat(initial.items().getFirst().storedResult()).isEqualTo("CREATED");
        verifyGuidance(1);

        var closedAt = jdbc.sql("""
            SELECT r.closed_at FROM migration_request r JOIN migration_source s USING(tenant_id,source_id,account_id)
            JOIN migration_match m USING(tenant_id,source_id,check_id,input_hash)
            WHERE r.tenant_id='001' AND r.request_id='001' AND r.account_id='pending'
              AND r.status='CLOSED' AND r.close_reason='TENANT_ENDED' AND s.is_closed AND s.legacy_member_cipher IS NOT NULL
            """).query(java.sql.Timestamp.class).single();

        recover("after-guidance", byCode(PENDING))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("RECOVERED"))
                .andExpect(jsonPath("$.data.isMigrationLinked").value(true));
        recovered(PENDING, next, true, 1);
        assertThat(count("account WHERE account_id='pending'")).isZero();
        assertThat(count("""
            migration_source WHERE tenant_id='001' AND source_id='001'
              AND is_closed AND account_id IS NULL AND legacy_member_cipher IS NULL
            """)).isOne();
        assertThat(count("migration_match WHERE tenant_id='001' AND source_id='001'"))
                .isZero();
        assertThat(jdbc.sql("""
            SELECT closed_at FROM migration_request WHERE tenant_id='001' AND request_id='001' AND source_id='001'
              AND status='CLOSED' AND close_reason='TENANT_ENDED' AND first_result='CREATED' AND final_result='CREATED'
              AND account_id IS NULL AND check_id IS NULL AND input_hash IS NULL
            """).query(java.sql.Timestamp.class).single()).isEqualTo(closedAt);
        assertThat(takeover.execute("001", request)).isEqualTo(initial);
        assertThat(count("outbox_event WHERE tenant_id='001' AND event_type='EV-ACC-13'"))
                .isZero();

        assertThat(count("outbox_event WHERE event_type='EV-ACC-12'")).isOne();
        assertThat(count("""
            migration_request r JOIN migration_source s USING(tenant_id,source_id,account_id)
            JOIN migration_match m USING(tenant_id,source_id,check_id,input_hash)
            JOIN outbox_event e ON e.event_id=r.first_login_event_id AND e.tenant_id=r.tenant_id
            WHERE r.tenant_id='002' AND r.request_id='002' AND r.source_id='002' AND r.account_id='alice'
              AND r.status='REGISTERED' AND r.final_result='LINKED' AND NOT s.is_closed AND s.legacy_member_cipher IS NOT NULL
              AND e.event_type='EV-ACC-12' AND e.occurred_at=r.first_login_completed_at
              AND (e.payload->>'completedAt')::timestamptz=r.first_login_completed_at
              AND e.payload->>'previousUserId'='pending' AND e.payload->>'userId'='alice'
              AND e.payload->'accountRequestIds'='["002"]'::jsonb
            """)).isOne();
    }

    @Test
    @DisplayName("F-ACC-33 D-ACC-80 모두 만료되면 복구만 확정하고 이관 통지를 남기지 않는다")
    void expired() throws Exception {
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '4 years'")
                .update();
        var cmd = byCode(PENDING);
        recover("expired", cmd)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isMigrationLinked").value(false));
        assertThat(count("migration_request WHERE close_reason='RETENTION_EXPIRED' AND account_id IS NULL"))
                .isEqualTo(2);
        recovered(PENDING, next, true, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unverified", "flow", "purpose", "number", "expired", "used", "invalidated", "same"})
    @DisplayName("API-ACC-83 미확인·다른 절차·다른 목적·번호 불일치·만료·소비·무효 문자로는 복구할 수 없다")
    void incorrect(String reason) throws Exception {
        var code = codes.issue("alice");
        var social = reason.equals("flow") ? social("RECOVERY") : null;
        String id;
        if (reason.equals("purpose")) {
            var proof = proof("alice", "CHANGE");
            var issue = verification.execute(new StartPhoneVerification.Command(NEW, "CHANGE", flow, proof));
            when(octomo.arrived(NEW, issue.message())).thenReturn(true);
            id = issue.verificationId();
            assertThat(checks.execute(id, flow).result()).isEqualTo("VERIFIED");
        } else if (reason.equals("unverified")) {
            id = verification
                    .execute(new StartPhoneVerification.Command(NEW, "RECOVERY", flow, flow))
                    .verificationId();
        } else if (reason.equals("expired")) {
            id = UUID.randomUUID().toString();
            jdbc.sql("""
              INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,verified_at,created_at,expires_at)
              VALUES (?,?,1,'RECOVERY',?,now()-interval '4 minutes',now()-interval '5 minutes',now())
              """)
                    .params(
                            id,
                            phone(NEW),
                            AccountInputs.digest("RECOVERY/" + flow).substring(0, 32)
                                    + AccountInputs.digest(flow).substring(0, 32))
                    .update();
        } else {
            id = verified(NEW, reason.equals("flow") ? UUID.randomUUID().toString() : flow);
            if (reason.equals("used"))
                jdbc.sql("UPDATE phone_challenge SET used_at=clock_timestamp()").update();
            if (reason.equals("invalidated"))
                jdbc.sql("UPDATE phone_challenge SET invalidated_at=clock_timestamp()")
                        .update();
        }
        var target = switch (reason) {
            case "number" -> PENDING;
            case "same" -> OLD;
            default -> NEW;
        };
        var cmd = new Command(OLD, target, id, social, social == null ? code : null, password, null);
        recover("wrong", cmd)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code")
                        .value(
                                Set.of("purpose", "same").contains(reason)
                                        ? "ACC_INVALID_REQUEST"
                                        : "ACC_CODE_NOT_VERIFIED"));
        assertThat(count("recovery_code WHERE code_hash IS NOT NULL")).isOne();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("login_session WHERE account_id='alice'")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"occupied", "birth", "mismatch", "rollback"})
    @DisplayName("F-ACC-33 점유·생년월일 누락·일부 불일치와 코드 발급 실패 시 모든 변경을 되돌린다")
    void failed(String reason) throws Exception {
        if (reason.equals("occupied")) citizen("bravo", NEW);
        if (reason.equals("birth")) jdbc.sql("""
            UPDATE citizen_profile SET birth_date_key=NULL,birth_date_key_version=NULL,birth_date_cipher=NULL
            WHERE account_id='alice'
            """).update();
        if (reason.equals("mismatch"))
            jdbc.sql(
                            "UPDATE migration_match SET birth_date_key=repeat('e',64),birth_date_key_version=1 WHERE tenant_id='002'")
                    .update();
        var cmd = byCode(reason.equals("occupied") ? NEW : PENDING);
        if (reason.equals("rollback")) {
            doThrow(ACC_TEMPORARY_UNAVAILABLE.failure()).when(codes).issue("alice");
            recover("failure", cmd)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        } else {
            recover("failure", cmd)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_PHONE_UNAVAILABLE"));
        }
        assertThat(count("migration_request WHERE account_id='pending' AND first_login_event_id IS NULL"))
                .isEqualTo(2);
        assertThat(count("migration_source WHERE account_id='pending'")).isEqualTo(2);
        assertThat(count("login_session WHERE account_id='alice'")).isOne();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isZero();
        assertThat(count("recovery_code WHERE code_hash IS NOT NULL")).isOne();
        assertThat(count("session_sync")).isZero();
        assertThat(jdbc.sql("""
            SELECT password_hash FROM account JOIN citizen_profile USING(account_id)
            WHERE account_id='alice' AND credential_version=1 AND phone_key=?
            """).param(phone(OLD)).query(String.class).single())
                .matches(hash -> passwords.matches(password, hash));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-ACC-33 동일 증빙을 동시에 쓰면 같은 키만 재전송으로 처리하고 코드와 통지는 한 번만 발급한다")
    void race(boolean sameKey) throws Exception {
        var cmd = byCode(PENDING);
        var pair =
                ConcurrentCalls.together(() -> outcome("first", cmd), () -> outcome(sameKey ? "first" : "second", cmd));
        assertThat(pair)
                .extracting(ConcurrentCalls.Outcome::value)
                .containsExactlyInAnyOrder("issued", sameKey ? "replayed" : "denied");
        recovered(PENDING, next, true, 2);
    }

    private String outcome(String key, Command command) {
        try {
            var result = recovery.execute(key, command);
            assertThat(result.result()).isEqualTo("RECOVERED");
            return result.recoveryCode() == null ? "replayed" : "issued";
        } catch (BusinessException e) {
            assertThat(e.getErrorCode()).isEqualTo(ACC_CODE_NOT_VERIFIED);
            return "denied";
        }
    }

    @Test
    @DisplayName("F-ACC-33 시민 전화번호 변경과 복구가 같은 번호를 선점하면 한 계정만 확정한다")
    void changeRace() throws Exception {
        citizen("bravo", "01000000003");
        String token = proof("bravo", "CHANGE");
        var issued = verification.execute(new StartPhoneVerification.Command(NEW, "CHANGE", flow, token));
        when(octomo.arrived(NEW, issued.message())).thenReturn(true);
        assertThat(checks.execute(issued.verificationId(), flow).result()).isEqualTo("VERIFIED");
        var change = new ChangeCitizenPhone.Command(NEW, issued.verificationId(), token);
        var cmd = byCode(NEW);
        var pair = ConcurrentCalls.together(
                () -> recover("recovery", cmd).andReturn().getResponse().getStatus(),
                () -> send("bravo", "change", change).andReturn().getResponse().getStatus());
        assertThat(pair).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(200, 409);
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isOne();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-02'")).isOne();
        assertThat(count("login_session")).isOne();
    }

    @Test
    @DisplayName("F-ACC-33 첫 로그인과 복구가 겹치면 기존 계정 인수와 첫 로그인 중 하나만 확정한다")
    void firstLoginRace() throws Exception {
        var first = approved();
        var cmd = byCode(PENDING);
        var pair = ConcurrentCalls.together(
                () -> {
                    try {
                        return complete.execute(first).result();
                    } catch (BusinessException e) {
                        assertThat(e.getErrorCode()).isIn(ACC_FIRST_LOGIN_PROOF_INVALID, ACC_FIRST_LOGIN_UNAVAILABLE);
                        return "CLOSED";
                    }
                },
                () -> "" + recover("recover", cmd).andReturn().getResponse().getStatus());
        boolean transferred = count("account WHERE account_id='pending'") == 0;
        assertThat(pair)
                .extracting(ConcurrentCalls.Outcome::value)
                .containsExactlyInAnyOrder(transferred ? "CLOSED" : "COMPLETED", transferred ? "200" : "409");
        assertThat(count("outbox_event WHERE event_type='EV-ACC-12'")).isEqualTo(2);
        assertThat(count("migration_request WHERE first_login_event_id IS NOT NULL"))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("API-ACC-83 세션 종료 준비가 실패하면 503으로 답하고 같은 요청으로 복구를 다시 시도할 수 있다")
    void retrySessionFailure() throws Exception {
        var cmd = byCode(NEW);
        doReturn(false, false, false).doCallRealMethod().when(replica).prepare(eq("alice"), anyLong());
        recover("retry", cmd)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_SESSION_SYNC_FAILED"));
        assertThat(count("account WHERE account_id='alice' AND credential_version=1"))
                .isOne();
        assertThat(count("login_session WHERE account_id='alice'")).isOne();
        assertThat(count("phone_challenge WHERE used_at IS NOT NULL")).isZero();
        assertThat(count("recovery_code WHERE code_hash IS NOT NULL")).isOne();
        assertThat(count("outbox_event")).isZero();
        recover("retry", cmd)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recoveryCode").isNotEmpty());
        recovered(NEW, next, true, 0);
    }

    @Test
    @DisplayName("F-ACC-33 세션 종료 준비 중 기록 순번이 바뀌면 최신 순번으로 다시 준비한다")
    void retrySequence() throws Exception {
        var cmd = byCode(NEW);
        doAnswer(inv -> {
                    var ready = inv.callRealMethod();
                    jdbc.sql("UPDATE account SET record_no=record_no+2 WHERE account_id='alice'")
                            .update();
                    jdbc.sql("UPDATE login_session SET record_no=record_no+2 WHERE account_id='alice'")
                            .update();
                    return ready;
                })
                .doCallRealMethod()
                .when(replica)
                .prepare(eq("alice"), anyLong());
        recover("sequence", cmd).andExpect(status().isOk());
        verify(replica).prepare("alice", 3L);
        recovered(NEW, next, true, 0);
    }

    @Test
    @DisplayName("F-ACC-33 기존 세션이 없으면 종료 통지 없이 복구하고 새 세션을 발급하지 않는다")
    void withoutSession() throws Exception {
        jdbc.sql("DELETE FROM login_session WHERE account_id='alice'").update();
        var cmd = byCode(NEW);
        recover("signed-out", cmd)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("RECOVERED"))
                .andExpect(jsonPath("$.data.session").doesNotExist())
                .andExpect(jsonPath("$.data.isMigrationLinked").value(false));
        assertThat(count("login_session")).isZero();
        assertThat(count("session_sync")).isZero();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-02'")).isZero();
        assertThat(count("outbox_event WHERE event_type IN ('EV-ACC-06','EV-ACC-11')"))
                .isEqualTo(2);
        assertThat(count("account WHERE account_id='alice' AND credential_version=2"))
                .isOne();
        assertThat(count("recovery_code WHERE code_hash IS NOT NULL")).isOne();
        verify(replica, never()).prepare(anyString(), anyLong());
    }
}
