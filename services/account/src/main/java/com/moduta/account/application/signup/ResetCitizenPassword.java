package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.*;
import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.domain.*;
import com.moduta.common.core.number.BusinessNumbers;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-06 시민 비밀번호 재설정 */
@Service
@RequiredArgsConstructor
public class ResetCitizenPassword {
    private final JdbcClient jdbc;
    private final SmsInstallation installation;
    private final SignupPhones phones;
    private final PersonalData data;
    private final Passwords passwords;
    private final SessionStore sessions;
    private final SessionTermination termination;
    private final LoginAudit audit;
    private final AccountSecurityNotice notices;
    private final BusinessNumbers numbers;
    private final TransactionTemplate tx;

    public record Command(String phone, String verificationId, String name, String birthDate, String newPassword) {
        @Override
        public String toString() {
            return "Reset[redacted]";
        }
    }

    public record Result(String result) {}

    private record Proof(String key, long keyVersion, String binding, String account, long version, boolean invalid) {}

    private record Verified(SessionState state, String hash) {
        @Override
        public String toString() {
            return "Verified[redacted]";
        }
    }

    public Result execute(Command c) {
        var input = new Command(
                AccountInputs.phone(c.phone()),
                CheckLookupPhone.requestId(c.verificationId()),
                AccountInputs.identityName(c.name()),
                AccountInputs.birthDate(c.birthDate()),
                c.newPassword());
        AccountInputs.password(input.newPassword());
        installation.accept(input.verificationId(), SmsInstallation.Step.RESET, "");
        return reset(input);
    }

    private Result reset(Command input) {
        // 비밀번호 연산과 Redis 준비 중에는 행 잠금을 잡지 않는다.
        var before = tx.execute(s -> verify(input));
        if (passwords.matches(input.newPassword(), before.hash())) throw ACC_PASSWORD_SAME.failure();
        String hash = passwords.hash(input.newPassword());
        var expected = before.state();
        for (int attempt = 0; attempt < 3; attempt++) {
            boolean prepared = expected.sessionId() == null || termination.prepare(expected);
            var snapshot = expected;
            var retry = tx.<Optional<SessionState>>execute(s -> {
                var current = verify(input);
                if (!current.hash().equals(before.hash())) throw ACC_RESET_FAILED.failure();
                var state = current.state();
                if (!prepared || state.recordNo() != snapshot.recordNo()) return Optional.of(state);
                var now = consume(input.verificationId());
                String id = state.accountId();
                if (state.sessionId() != null) termination.endPrepared(state, now, "PASSWORD_RESET");
                jdbc.sql(
                                "UPDATE account SET password_hash=?,credential_version=credential_version+1 WHERE account_id=?")
                        .params(hash, id)
                        .update();
                audit.changed("PASSWORD_RESET", id, "CITIZEN", id, null, now);
                notices.notifyOwner(id, numbers.next(), now, "PASSWORD_RESET");
                return Optional.empty();
            });
            if (retry.isEmpty()) return new Result("RESET");
            expected = retry.get();
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private Verified verify(Command input) {
        var phone = phones.lock(input.phone());
        // 번호 → 계정 → 인증 순서로 잠근다. 일반 비밀번호 변경도 계정부터 잠근다.
        String id = input.verificationId();
        var account =
                jdbc.sql("""
                SELECT account_id FROM phone_challenge JOIN account a USING(account_id) WHERE challenge_id=? AND purpose='RESET'
                    AND verified_at IS NOT NULL AND used_at IS NULL AND account_id IS NOT NULL
                    AND expires_at>clock_timestamp() FOR UPDATE OF a
                """).param(id).query(String.class).optional().orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        // 계정 잠금 대기 중 다른 로그인이 끝났을 수 있으므로 새 문장에서 현재 세션을 읽는다.
        var state = sessions.find(account, false).orElseThrow(ACC_RESET_FAILED::failure);
        var proof = jdbc.sql("""
                SELECT phone_key,phone_key_version,binding_hash,account_id,credential_version,invalidated_at IS NOT NULL
                FROM phone_challenge WHERE challenge_id=? AND purpose='RESET'
                    AND verified_at IS NOT NULL AND used_at IS NULL AND expires_at>clock_timestamp()
                FOR UPDATE
                """)
                .param(id)
                .query((r, n) -> new Proof(
                        r.getString(1), r.getLong(2), r.getString(3), r.getString(4), r.getLong(5), r.getBoolean(6)))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        if (!account.equals(proof.account())
                || !phones.atVersion(input.phone(), proof.keyVersion()).key().equals(proof.key()))
            throw ACC_CODE_NOT_VERIFIED.failure();
        // F-ACC-07은 아직 사용하지 않은 RESET을 무효화한다. 자격 변경과 단순 재발급을 구분한다.
        if (!"CITIZEN".equals(state.roleCode())
                || !"ACTIVE".equals(state.status())
                || proof.version() != state.credentialVersion()
                || !proof.binding()
                        .equals(StartPhoneChallenge.resetBinding(
                                id, proof.key(), account, state.credentialVersion(), state.stateVersion())))
            throw ACC_RESET_FAILED.failure();
        if (proof.invalid()) throw ACC_CODE_NOT_VERIFIED.failure();

        return jdbc.sql("""
                SELECT a.password_hash,p.identity_key,p.identity_key_version,p.birth_date_key,p.birth_date_key_version
                FROM account a JOIN citizen_profile p USING(account_id)
                WHERE a.account_id=? AND a.login_id IS NOT NULL AND a.password_hash IS NOT NULL
                  AND p.verified_at IS NOT NULL AND p.phone_key=? AND p.phone_key_version=?
                FOR UPDATE OF p
                """)
                .params(account, phone.key(), phone.version())
                .query((r, n) -> {
                    String name = r.getString(2), birth = r.getString(4);
                    if (name == null || birth == null) throw ACC_CODE_NOT_VERIFIED.failure();
                    boolean sameName = name.equals(
                            data.digest("identity", r.getLong(3), "PHONE_NAME", input.phone(), input.name()));
                    boolean sameBirth = birth.equals(data.digest(
                            "birth-date", r.getLong(5), "PHONE_BIRTH_DATE", input.phone(), input.birthDate()));
                    if (!sameName || !sameBirth) throw ACC_CODE_NOT_VERIFIED.failure();
                    return new Verified(state, r.getString(1));
                })
                .optional()
                .orElseThrow(ACC_RESET_FAILED::failure);
    }

    private Instant consume(String id) {
        return jdbc.sql("""
            UPDATE phone_challenge SET used_at=clock_timestamp()
            WHERE challenge_id=? AND purpose='RESET' AND verified_at IS NOT NULL
                AND used_at IS NULL AND invalidated_at IS NULL AND expires_at>clock_timestamp()
            RETURNING used_at
            """)
                .param(id)
                .query(Timestamp.class)
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure)
                .toInstant();
    }
}
