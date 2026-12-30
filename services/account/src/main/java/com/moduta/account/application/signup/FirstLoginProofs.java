package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.core.number.BusinessNumbers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-30 이관 회원 첫 로그인. 인증 수명과 회원별 동의 신청을 분리한다. */
@Component
@RequiredArgsConstructor
class FirstLoginProofs {
    private final JdbcClient jdbc;
    private final PersonalData data;
    private final BusinessNumbers numbers;
    private final FirstLoginRegistrations registrations;
    private final JsonMapper json;

    record Identity(String phone, String name, String birth) {
        @Override
        public String toString() {
            return "Identity[redacted]";
        }
    }

    record Issued(
            @Nullable AccountError failure,
            @Nullable String token,
            @Nullable Instant expires,
            @Nullable String flow,
            @Nullable String next) {
        static Issued denied(AccountError error) {
            return new Issued(error, null, null, null, null);
        }

        @Override
        public String toString() {
            return "Issued[redacted]";
        }
    }

    record Locked(
            String user,
            String hash,
            String flow,
            @Nullable String request,
            boolean active,
            Instant now,
            byte @Nullable [] cipher) {
        @Override
        public String toString() {
            return "Locked[redacted]";
        }
    }

    private Instant now() {
        return jdbc.sql("SELECT clock_timestamp()")
                .query(Timestamp.class)
                .single()
                .toInstant();
    }

    // 계정 잠금 안에서만 발급한다. 기존 동의 신청은 이전 확인값의 수명과 무관하다.
    Issued issue(String user, Identity identity) {
        var time = now();
        var reason = registrations.inspect(user, identity, time, false).denial();
        if (reason != null) return Issued.denied(reason);
        record Application(String flow, String status) {}
        var app = jdbc.sql(
                        "SELECT flow_id,status FROM first_login_application WHERE account_id=? AND status IN ('IN_PROGRESS','APPROVED')")
                .param(user)
                .query((r, n) -> new Application(r.getString(1), r.getString(2)))
                .optional();
        String flow = app.map(Application::flow).orElseGet(numbers::next);
        String next = app.map(a -> a.status().equals("APPROVED") ? "COMPLETION" : "CONSENT_RETRY")
                .orElse("CONSENT");
        var expires = time.plusSeconds(1800);
        var payload = "fl_" + time.toEpochMilli() + "." + data.randomToken(24);
        String token = payload + "." + signature(payload), hash = AccountInputs.digest(token);
        jdbc.sql("""
            UPDATE signup_proof SET status='INVALID', pending_cipher=NULL
            WHERE account_id=? AND proof_type='FIRST_LOGIN' AND status IN ('ISSUED','IN_USE')
            """).param(user).update();
        jdbc.sql("""
            INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,account_id,flow_id,pending_cipher,created_at,expires_at)
            SELECT ?,'FIRST_LOGIN','ISSUED',phone_key,account_id,?,?,?,? FROM citizen_profile WHERE account_id=?
            """)
                .params(
                        hash,
                        flow,
                        data.seal("signup_proof", hash, "pending_cipher", json.writeValueAsString(identity)),
                        Timestamp.from(time),
                        Timestamp.from(expires),
                        user)
                .update();
        if (app.isPresent()) bind(hash, user);
        return new Issued(null, token, expires, flow, next);
    }

    void bind(String hash, String user) {
        if (jdbc.sql("""
            UPDATE signup_proof p SET status='IN_USE',signup_request_id=a.signup_request_id,
                input_hash=a.input_hash,presentation_id=a.presentation_id,selection=a.selection
            FROM first_login_application a WHERE p.proof_hash=? AND p.account_id=? AND p.proof_type='FIRST_LOGIN'
              AND p.status='ISSUED' AND a.account_id=p.account_id AND a.flow_id=p.flow_id
              AND a.status IN ('IN_PROGRESS','APPROVED')
            """).params(hash, user).update() != 1) throw ACC_FIRST_LOGIN_PROOF_INVALID.failure();
    }

    private String signature(String payload) {
        return data.digest("migration", 1, "FIRST_LOGIN_PROOF", payload);
    }

    Locked lock(String token) {
        if (token == null || !token.matches("fl_[0-9]{13}[.][A-Za-z0-9_-]{32}[.][0-9a-f]{64}"))
            throw ACC_FIRST_LOGIN_PROOF_INVALID.failure();
        int split = token.lastIndexOf('.');
        if (!MessageDigest.isEqual(
                signature(token.substring(0, split)).getBytes(StandardCharsets.US_ASCII),
                token.substring(split + 1).getBytes(StandardCharsets.US_ASCII)))
            throw ACC_FIRST_LOGIN_PROOF_INVALID.failure();
        var hash = AccountInputs.digest(token);
        // API-ACC-93도 계정을 먼저 잠근다. 잠금 대기 중 파기될 수 있으므로 증표를 다시 읽는다.
        record Owner(String user, String status) {}
        var owner = jdbc.sql("""
            SELECT a.account_id,a.status FROM account a JOIN signup_proof p USING(account_id)
            WHERE p.proof_hash=? AND p.proof_type='FIRST_LOGIN' AND a.role_code='CITIZEN' FOR UPDATE OF a
            """)
                .param(hash)
                .query((r, n) -> new Owner(r.getString(1), r.getString(2)))
                .optional();
        var time = now();
        if (owner.isEmpty()) {
            if (!time.isBefore(
                    Instant.ofEpochMilli(Long.parseLong(token.substring(3, 16))).plusSeconds(1800)))
                throw ACC_FIRST_LOGIN_PROOF_INVALID.failure();
            throw ACC_FIRST_LOGIN_UNAVAILABLE.failure();
        }
        var account = owner.get();
        if (!Set.of("FIRST_LOGIN", "ACTIVE").contains(account.status())) throw ACC_FIRST_LOGIN_UNAVAILABLE.failure();
        return jdbc.sql("""
            SELECT p.flow_id,p.signup_request_id,p.pending_cipher,p.status FROM signup_proof p
            JOIN citizen_profile c USING(account_id)
            WHERE p.proof_hash=? AND p.account_id=? AND p.proof_type='FIRST_LOGIN'
              AND p.expires_at>? AND p.subject_key=c.phone_key AND p.status<>'INVALID' FOR UPDATE OF p,c
            """)
                .params(hash, account.user(), Timestamp.from(time))
                .query((r, n) -> {
                    boolean active = account.status().equals("ACTIVE");
                    if (active != "USED".equals(r.getString(4))) throw ACC_FIRST_LOGIN_PROOF_INVALID.failure();
                    return new Locked(
                            account.user(), hash, r.getString(1), r.getString(2), active, time, r.getBytes(3));
                })
                .optional()
                .orElseThrow(ACC_FIRST_LOGIN_PROOF_INVALID::failure);
    }

    Identity identity(Locked proof) {
        if (proof.cipher() == null) throw ACC_FIRST_LOGIN_PROOF_INVALID.failure();
        return json.readValue(
                data.open("signup_proof", proof.hash(), "pending_cipher", proof.cipher()), Identity.class);
    }
}
