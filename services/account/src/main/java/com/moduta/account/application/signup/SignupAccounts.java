package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.*;
import com.moduta.account.domain.*;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-01 시민 전화번호 회원가입. 기존 번호를 이전하지 않고 만료된 가입 신청만 정리한다. */
@Component
@RequiredArgsConstructor
class SignupAccounts {
    private final JdbcClient jdbc;
    private final PersonalData data;
    private final LoginAudit audit;
    private final MigrationLinks migrations;
    private final Outbox outbox;
    private final BusinessNumbers numbers;

    record Cleanup(String userId, String signupRequestId, String flowType, String reason) {}

    private String identity(String phone, String name, long version) {
        return data.digest("identity", version, "PHONE_NAME", phone, name.replaceAll("(?U)\\s+", ""));
    }

    void discardExpiredSignup(String accountId) {
        var request = jdbc.sql(
                        "SELECT signup_request_id FROM signup_proof WHERE account_id=? AND proof_type='PHONE' AND status='IN_USE' FOR UPDATE")
                .param(accountId)
                .query(String.class)
                .optional()
                .orElseThrow(ACC_SIGNUP_IN_PROGRESS::failure);
        discard(accountId, request, "STALE", true);
    }

    void discard(String id, String request, String reason, boolean notify) {
        if (jdbc.sql(
                                "UPDATE signup_proof SET status='INVALID',account_id=NULL,input_hash=NULL,selection=NULL,pending_cipher=NULL WHERE signup_request_id=? AND account_id=? AND status='IN_USE'")
                        .params(request, id)
                        .update()
                != 1) throw ACC_SIGNUP_PROOF_INVALID.failure();
        jdbc.sql("DELETE FROM citizen_profile WHERE account_id=?").param(id).update();
        if (jdbc.sql("DELETE FROM account WHERE account_id=? AND status='JOINING'")
                        .param(id)
                        .update()
                != 1) throw ACC_SIGNUP_PROOF_INVALID.failure();
        if (notify)
            outbox.add(OutboxEvent.of(
                    new EventType<>("EV-ACC-01", 1, Cleanup.class),
                    "signup-consent-cleanup-requested",
                    request,
                    new Cleanup(id, request, "PHONE", reason)));
    }

    static final class PhoneConflict extends RuntimeException {}

    private String birthDateKey(String phone, String birthDate, long version) {
        return data.digest("birth-date", version, "PHONE_BIRTH_DATE", phone, birthDate);
    }

    String pendingPasswordHash(String id, String phone, String birthDate) {
        return jdbc.sql("""
                SELECT password_hash, birth_date_key, birth_date_key_version
                FROM account JOIN citizen_profile USING (account_id)
                WHERE account_id=? AND status='JOINING' AND birth_date_key IS NOT NULL
                """)
                .param(id)
                .query((r, n) -> {
                    var key = birthDateKey(phone, birthDate, r.getLong("birth_date_key_version"));
                    if (!key.equals(r.getString("birth_date_key"))) throw ACC_SIGNUP_PROOF_INVALID.failure();
                    return r.getString("password_hash");
                })
                .optional()
                .orElseThrow(ACC_SIGNUP_PROOF_INVALID::failure);
    }

    void profile(String id, SignupPhones.Phone key, String phone, String name, String birthDate, Instant now) {
        var v = data.version("identity");
        long birthDateVersion = data.version("birth-date");
        if (jdbc.sql("""
                                INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,
                                    verified_at,identity_key,identity_key_version,identity_key_source,name_cipher,
                                    birth_date_key,birth_date_key_version,birth_date_cipher)
                                VALUES (?,'CITIZEN',?,?,?,?,?,?,'PHONE_NAME',?,?,?,?)
                                ON CONFLICT (phone_key) WHERE phone_key IS NOT NULL DO NOTHING
                                """)
                        .params(
                                id,
                                key.key(),
                                key.version(),
                                data.seal("citizen_profile", id, "phone_cipher", phone),
                                Timestamp.from(now),
                                identity(phone, name, v),
                                v,
                                data.seal("citizen_profile", id, "name_cipher", name),
                                birthDateKey(phone, birthDate, birthDateVersion),
                                birthDateVersion,
                                data.seal("citizen_profile", id, "birth_date_cipher", birthDate))
                        .update()
                != 1) throw new PhoneConflict();
    }

    String complete(String id, String phone) {
        // 가입과 같은 거래에서 연결하는 대기 건은 DB의 기한 판정과 동일한 시계를 쓴다.
        var now = jdbc.sql("""
                UPDATE account SET status='ACTIVE',state_version=state_version+1,joined_at=clock_timestamp()
                WHERE account_id=? AND status='JOINING' RETURNING joined_at
                """)
                .param(id)
                .query((row, n) -> row.getTimestamp(1).toInstant())
                .optional()
                .orElseThrow(ACC_SIGNUP_PROOF_INVALID::failure);
        migrations.onSignup(id, phone, now);
        return issueRecoveryCode(id, now, "SIGNUP_COMPLETED");
    }

    String issueRecoveryCode(String id, Instant now, String action) {
        String code = data.randomToken(24), codeId = numbers.next();
        long version = data.version("recovery");
        jdbc.sql("INSERT INTO recovery_code(code_id,account_id,code_hash,code_hash_version) VALUES (?,?,?,?)")
                .params(codeId, id, data.digest("recovery", version, id, codeId, code), version)
                .update();
        audit.changed(action, id, "CITIZEN", id, null, now);
        return code;
    }
}
