package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.signup.RecoverCitizenAccount.Command;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.security.SecureRandom;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-33 시민 계정 복구. 소유자 증빙과 입력 검증. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RecoverCitizenAccountIntegrationTest {
    private static final String OLD = "01000000001", NEXT = "01000000002";
    private final String key = UUID.randomUUID().toString();
    private final String verification = UUID.randomUUID().toString();
    private final String password = "Old!3a" + UUID.randomUUID();
    private final String nextPassword = "New!3a" + UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Passwords passwords;

    @Autowired
    RecoveryCodes codes;

    @Autowired
    PersonalData data;

    @Autowired
    RecoverCitizenAccount recovery;

    @Autowired
    RecoveryOwner owner;

    @Autowired
    TransactionTemplate tx;

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry r) {
        var random = new SecureRandom();
        for (String name : List.of("phone.keys.1", "recovery.keys.1", "recovery.keys.3")) {
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);
            r.add("moduta.account.protection." + name, () -> Base64.getEncoder().encodeToString(bytes));
        }
        r.add("moduta.account.protection.recovery.version", () -> "3");
    }

    @BeforeEach
    void member() {
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at,session_version)
            VALUES ('alice','CITIZEN','ACTIVE','alice',?,now(),1)
            """).param(passwords.hash(password)).update();
        jdbc.sql("""
            INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at)
            VALUES ('alice','CITIZEN',?,1,decode('01'||repeat('ee',50),'hex'),now())
            """).param(data.digest("phone", 1, OLD)).update();
        jdbc.sql("""
            INSERT INTO login_session(account_id,session_id,session_version,record_no,login_at,absolute_expires_at,is_auto_login)
            VALUES ('alice','old-session',1,0,now(),now()+interval '1 day',false)
            """).update();
    }

    private Command code(String value) {
        return new Command("+82 10-0000-0001", NEXT, verification, null, value, null, nextPassword);
    }

    private Command social(String purpose) {
        String proof = data.randomToken(32);
        jdbc.sql("""
            INSERT INTO social_link(provider,subject_key,account_id) VALUES ('KAKAO',repeat('a',64),'alice')
            """).update();
        jdbc.sql("""
            INSERT INTO security_ticket(ticket_hash,stage,purpose,flow_id,account_id,credential_version,
                 provider,subject_key,linked_at,expires_at)
            SELECT ?,'SOCIAL',?,gen_random_uuid()::text,account_id,1,provider,subject_key,created_at,
                 clock_timestamp()+interval '10 minutes' FROM social_link
            """).params(AccountInputs.digest(proof), purpose).update();
        return new Command(OLD, NEXT, verification, proof, null, password, null);
    }

    private ResultActions send(String header, Object command) throws Exception {
        var request = post("/account/recoveries")
                .with(fromGateway())
                .contentType("application/json")
                .content(json.writeValueAsBytes(command));
        if (header != null) request.header("Idempotency-Key", header);
        return mvc.perform(request);
    }

    private void invalid(String header, Object command) throws Exception {
        send(header, command)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("API-ACC-83 숫자와 불리언은 증빙이나 비밀번호 문자열로 받지 않는다")
    void strictStrings() throws Exception {
        for (var field : List.of("recoveryCode", "socialProof", "currentPassword")) {
            var body = new HashMap<String, Object>();
            body.put("previousPhone", OLD);
            body.put("newPhone", NEXT);
            body.put("verificationId", verification);
            body.put("newPassword", nextPassword);
            if (field.equals("currentPassword")) body.put("recoveryCode", "test-code");
            body.put(field, field.equals("socialProof") ? false : 123);
            invalid(key, body);
        }
    }

    private void denied(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_CODE_NOT_VERIFIED));
    }

    private void unchanged() {
        assertThat(jdbc.sql("""
            SELECT a.password_hash FROM account a JOIN citizen_profile p USING(account_id)
            JOIN login_session s USING(account_id)
            WHERE a.account_id='alice' AND a.credential_version=1 AND p.phone_key=? AND s.session_id='old-session'
            """)
                        .param(data.digest("phone", 1, OLD))
                        .query(String.class)
                        .single())
                .satisfies(hash -> assertThat(passwords.matches(password, hash)).isTrue());
        assertThat(jdbc.sql("""
            SELECT (SELECT count(*) FROM outbox_event)+(SELECT count(*) FROM idempotency_key)
                +(SELECT count(*) FROM audit_receipt)
            """).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("API-ACC-83 공개 요청의 멱등 키와 두 전화번호, 문자 확인 UUID를 검증한다")
    void inputs() throws Exception {
        var c = code("test-code");
        invalid(null, c);
        invalid("  ", c);
        invalid("a".repeat(81), c);
        invalid(key, new Command(null, NEXT, verification, null, "test-code", password, null));
        invalid(key, new Command(OLD, "012", verification, null, "test-code", password, null));
        invalid(key, new Command(OLD, NEXT, "1-1-1-1-1", null, "test-code", password, null));
        invalid(key, new Command(OLD, NEXT, null, null, "test-code", password, null));
        unchanged();
    }

    @Test
    @DisplayName("F-ACC-33 비밀번호 단독·두 증빙 동시 제출·빈 증빙·분실 시 새 비밀번호 누락을 거절한다")
    void credentials() throws Exception {
        invalid(key, new Command(OLD, NEXT, verification, null, null, password, null));
        invalid(key, new Command(OLD, NEXT, verification, "proof", "code", password, null));
        invalid(key, new Command(OLD, NEXT, verification, " ", null, password, null));
        invalid(key, code(" "));
        invalid(key, new Command(OLD, NEXT, verification, null, "code", null, null));
        invalid(key, new Command(OLD, NEXT, verification, null, "code", null, "weak"));
        invalid(key, new Command(OLD, NEXT, verification, null, "code", " ", nextPassword));
        unchanged();
    }

    @Test
    @DisplayName("F-ACC-33 발급 당시 키로 복구 코드를 대조하고 교체·사용 완료된 코드는 거절한다")
    void historicalKey() {
        String value = data.randomToken(24);
        jdbc.sql("""
            INSERT INTO recovery_code(code_id,account_id,code_hash,code_hash_version)
            VALUES ('first','alice',?,1)
            """).param(data.digest("recovery", 1, "alice", "first", value)).update();
        var c = code(value).validated();
        assertThat(data.version("recovery")).isEqualTo(3);
        var before = recovery.verify(c);
        assertThat(before.account()).isEqualTo("alice");
        assertThat(c.toString()).doesNotContain(value, nextPassword, OLD, NEXT);
        assertThat(before.toString()).doesNotContain(before.passwordHash());
        denied(() -> recovery.verify(code(value + "x").validated()));
        codes.revoke("alice");
        var other = code(codes.issue("alice")).validated();
        denied(() -> tx.executeWithoutResult(s -> owner.recheck(c, before)));
        assertThat(recovery.verify(other)).isEqualTo(before);
        jdbc.sql(
                        "UPDATE recovery_code SET code_hash=NULL,code_hash_version=NULL,used_at=now() WHERE code_hash IS NOT NULL")
                .update();
        denied(() -> recovery.verify(other));
        unchanged();
    }

    @Test
    @DisplayName("API-ACC-83 발급 키를 읽을 수 없으면 503으로 답하고 기존 코드와 자격을 보존한다")
    void keyUnavailable() throws Exception {
        jdbc.sql("""
            INSERT INTO recovery_code(code_id,account_id,code_hash,code_hash_version)
            VALUES ('first','alice',repeat('a',64),99)
            """).update();
        send(key, code(data.randomToken(24)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACC_TEMPORARY_UNAVAILABLE"));
        assertThat(jdbc.sql("SELECT code_hash FROM recovery_code WHERE code_hash_version=99")
                        .query(String.class)
                        .single())
                .isEqualTo("a".repeat(64));
        unchanged();
    }

    @Test
    @DisplayName("F-ACC-33 소셜 증표와 현재 비밀번호를 모두 확인하고 연결 해제·재연결을 확정 전에 거절한다")
    void socialProof() throws Exception {
        var c = social("RECOVERY");
        var before = recovery.verify(c);
        assertThat(before.account()).isEqualTo("alice");
        assertThat(c.toString()).doesNotContain(c.socialProof(), password);
        var wrong = new Command(OLD, NEXT, verification, c.socialProof(), null, "wrong", nextPassword);
        denied(() -> recovery.verify(wrong));
        send(key, wrong)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
        send(key, c)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"));
        assertThat(recovery.verify(c)).isEqualTo(before);
        jdbc.sql("DELETE FROM social_link").update();
        denied(() -> tx.executeWithoutResult(s -> owner.recheck(c, before)));
        jdbc.sql("""
            INSERT INTO social_link(provider,subject_key,account_id,created_at)
            SELECT provider,subject_key,account_id,linked_at+interval '1 second' FROM security_ticket
            """).update();
        denied(() -> tx.executeWithoutResult(s -> owner.recheck(c, before)));
        unchanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CHANGE", "REISSUE"})
    @DisplayName("API-ACC-83 변경·재발급 증표는 목적 오류이며 소비하지 않는다")
    void otherPurpose(String purpose) throws Exception {
        invalid(key, social(purpose));
        assertThat(jdbc.sql("SELECT purpose FROM security_ticket")
                        .query(String.class)
                        .single())
                .isEqualTo(purpose);
    }

    @Test
    @DisplayName("F-ACC-33 타인의 증표와 만료·소비된 증표는 거절한다")
    void invalidSocial() {
        var c = social("RECOVERY");
        jdbc.sql("""
            INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
            SELECT 'bravo','CITIZEN','ACTIVE','bravo',password_hash,now() FROM account WHERE account_id='alice'
            """).update();
        jdbc.sql("""
            INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,verified_at)
            VALUES ('bravo','CITIZEN',?,1,decode('01'||repeat('ee',50),'hex'),now())
            """).param(data.digest("phone", 1, "01000000003")).update();
        denied(() ->
                recovery.verify(new Command("01000000003", NEXT, verification, c.socialProof(), null, password, null)));
        var before = recovery.verify(c);
        jdbc.sql("UPDATE security_ticket SET created_at=now()-interval '10 minutes',expires_at=now()")
                .update();
        denied(() -> tx.executeWithoutResult(s -> owner.recheck(c, before)));
        jdbc.sql("DELETE FROM security_ticket").update();
        denied(() -> recovery.verify(c));
        unchanged();
    }

    @Test
    @DisplayName("F-ACC-33 자격 변경·탈퇴 처리·기존 번호 불일치를 재검사한다")
    void changedAccount() {
        var c = code(codes.issue("alice")).validated();
        var before = recovery.verify(c);
        jdbc.sql("UPDATE account SET credential_version=credential_version+1").update();
        denied(() -> tx.executeWithoutResult(s -> owner.recheck(c, before)));
        denied(() -> recovery.verify(new Command(NEXT, OLD, verification, null, c.recoveryCode(), null, nextPassword)));
        jdbc.sql("UPDATE account SET status='WITHDRAWING'").update();
        denied(() -> recovery.verify(c));
    }

    @Test
    @DisplayName("API-ACC-83 문자 확인이 없는 같은 요청이 겹쳐도 복구·코드 소모·멱등 결과 저장을 하지 않는다")
    void simultaneous() {
        var c = code(codes.issue("alice"));
        var results = ConcurrentCalls.twice(() -> send(key, c)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_CODE_NOT_VERIFIED"))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn()
                .getResponse()
                .getStatus());
        assertThat(results).allSatisfy(r -> {
            assertThat(r.error()).isNull();
            assertThat(r.value()).isEqualTo(400);
        });
        assertThat(recovery.verify(c.validated()).account()).isEqualTo("alice");
        assertThat(jdbc.sql("SELECT count(*) FROM recovery_code")
                        .query(Long.class)
                        .single())
                .isOne();
        unchanged();
    }
}
