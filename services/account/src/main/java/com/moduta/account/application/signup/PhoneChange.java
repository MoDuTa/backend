package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.domain.*;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구. 번호 점유와 이관 판정을 공유한다. */
@Component
@RequiredArgsConstructor
public class PhoneChange {
    private final JdbcClient jdbc;
    private final PersonalData data;
    private final SignupPhones phones;
    private final SessionStore sessions;
    private final SessionTermination termination;
    private final PhoneHandover handover;
    private final MigrationLinks migrations;
    private final DatabaseTime time;
    private final LoginAudit audit;
    private final AccountSecurityNotice notices;
    private final BusinessNumbers numbers;

    public record Input(String number, String verification, String hash) {
        @Override
        public String toString() {
            return "PhoneChange[redacted]";
        }
    }

    public record Result(String result, boolean isMigrationLinked) {}

    public record Locked(
            SessionState state,
            boolean same,
            boolean detached,
            boolean missingBirth,
            @Nullable String previous,
            boolean occupied,
            SignupPhones.Phone phone) {}

    private record Owner(
            String user, String status, @Nullable String key, boolean missingBirth) {}

    public Input input(String number, String verification, String proof) {
        if (proof == null || proof.isBlank()) throw ACC_INVALID_REQUEST.failure();
        return new Input(
                AccountInputs.phone(number), CheckLookupPhone.requestId(verification), AccountInputs.digest(proof));
    }

    public boolean sameNumber(String user, Input input) {
        var key = phones.atVersion(input.number(), data.version("phone"));
        return jdbc.sql("SELECT EXISTS(SELECT FROM citizen_profile WHERE account_id=? AND phone_key=?)")
                .params(user, key.key())
                .query(Boolean.class)
                .single();
    }

    public Locked lock(String user, Input input, boolean detached) {
        return lock(user, input.number(), detached, detached ? ACC_REPHONE_PROOF_INVALID : ACC_ACCOUNT_NOT_ACTIVE);
    }

    Locked lockRecovery(String user, String number) {
        return lock(user, number, false, ACC_CODE_NOT_VERIFIED);
    }

    private Locked lock(String user, String number, boolean detached, AccountError error) {
        var phone = phones.lock(number);
        // 가입과 같은 번호 잠금 뒤 두 계정은 항상 회원 번호 순으로 잠근다.
        var owners = jdbc.sql("""
            SELECT a.account_id,a.status,p.phone_key,p.birth_date_cipher IS NULL FROM account a JOIN citizen_profile p USING(account_id)
            WHERE a.role_code='CITIZEN' AND (a.account_id=? OR p.phone_key=?)
            ORDER BY a.account_id FOR UPDATE OF a,p
            """)
                .params(user, phone.key())
                .query((r, n) -> new Owner(r.getString(1), r.getString(2), r.getString(3), r.getBoolean(4)))
                .list();
        var self =
                owners.stream().filter(o -> user.equals(o.user())).findFirst().orElseThrow(error::failure);
        if (!"ACTIVE".equals(self.status()) || detached != (self.key() == null)) throw error.failure();
        var state = sessions.find(user, false).orElseThrow(error::failure);
        if (detached && state.sessionId() != null) throw error.failure();
        var other =
                owners.stream().filter(o -> !user.equals(o.user())).findFirst().orElse(null);
        boolean occupied = other != null && !"FIRST_LOGIN".equals(other.status());
        if (other != null && !occupied) handover.lock(other.user());
        return new Locked(
                state,
                phone.key().equals(self.key()),
                detached,
                self.missingBirth(),
                other == null ? null : other.user(),
                occupied,
                phone);
    }

    public Result confirm(Locked locked, Input input, @Nullable String flow) {
        verify(locked, input, flow);
        return apply(locked, input.number(), false);
    }

    Result recover(Locked locked, RecoverCitizenAccount.Command input, @Nullable String socialFlow) {
        verifyRecovery(input, socialFlow);
        consume(input.verificationId());
        return apply(locked, input.newPhone(), true);
    }

    private Result apply(Locked locked, String number, boolean recovery) {
        var state = locked.state();
        String user = state.accountId();
        String action = recovery ? "ACCOUNT_RECOVERED" : "PHONE_CHANGED";
        // 유효한 본인 증표와 문자 확인 없이는 다른 계정의 번호 점유 여부를 드러내지 않는다.
        if (locked.occupied() || locked.missingBirth()) throw ACC_PHONE_UNAVAILABLE.failure();
        if (locked.same()) return new Result("UNCHANGED", false);
        var at = time.now();
        var previous = locked.previous();
        var plan = previous == null ? PhoneHandover.Plan.empty() : handover.prepare(previous, at);
        var identity = save(user, number, locked.phone(), plan, at);
        if (previous != null) handover.transfer(previous, user, plan, identity, at);
        // 아직 소유자가 없는 가입 대기는 종전 계정에서 넘겨받은 건과 구분한다.
        migrations.onPhoneChange(user, number, at);
        if (state.sessionId() != null) termination.endPrepared(state, at, action);
        if (jdbc.sql(
                                "UPDATE account SET credential_version=credential_version+1 WHERE account_id=? AND status='ACTIVE' AND credential_version=?")
                        .params(user, state.credentialVersion())
                        .update()
                != 1) throw ACC_PHONE_UNAVAILABLE.failure();
        audit.changed(action, user, "CITIZEN", previous == null ? user : previous, null, at);
        notices.notifyOwner(user, numbers.next(), at, action);
        if (!plan.requests().isEmpty()) notices.notifyOwner(user, numbers.next(), at, "MIGRATION_LINKED");
        return new Result(
                recovery ? "RECOVERED" : locked.detached() ? "REGISTERED" : "CHANGED",
                !plan.requests().isEmpty());
    }

    private record Verified(
            String phone,
            long version,
            String binding,
            @Nullable String user,
            long credential) {}

    private Verified challenge(String id, boolean recovery) {
        return jdbc.sql("""
            SELECT phone_key,phone_key_version,binding_hash,account_id,credential_version,purpose,
                   verified_at IS NOT NULL AND used_at IS NULL AND invalidated_at IS NULL AND expires_at>clock_timestamp()
            FROM phone_challenge WHERE challenge_id=? FOR UPDATE
            """)
                .param(id)
                .query((r, n) -> {
                    if (recovery && !"RECOVERY".equals(r.getString(6))) throw ACC_INVALID_REQUEST.failure();
                    if ((!recovery && !"CHANGE".equals(r.getString(6))) || !r.getBoolean(7))
                        throw ACC_CODE_NOT_VERIFIED.failure();
                    return new Verified(r.getString(1), r.getLong(2), r.getString(3), r.getString(4), r.getLong(5));
                })
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
    }

    void verifyRecovery(RecoverCitizenAccount.Command input, @Nullable String socialFlow) {
        var row = challenge(input.verificationId(), true);
        // 코드 경로는 API-ACC-81에서 두 대조값을 확인한 요청 번호로 절차를 찾는다.
        if (row.user() != null
                || row.binding().length() != 64
                || !phones.atVersion(input.newPhone(), row.version()).key().equals(row.phone())
                || (socialFlow != null && !row.binding().equals(StartPhoneVerification.recoveryBinding(socialFlow))))
            throw ACC_CODE_NOT_VERIFIED.failure();
    }

    private void verify(Locked locked, Input input, @Nullable String flow) {
        var row = challenge(input.verification(), false);
        if (!locked.state().accountId().equals(row.user())
                || row.credential() != locked.state().credentialVersion()
                || row.binding().length() != 64
                || !row.binding().endsWith(input.hash().substring(0, 32)))
            throw (locked.detached() ? ACC_REPHONE_PROOF_INVALID : ACC_CODE_NOT_VERIFIED).failure();
        if (!phones.atVersion(input.number(), row.version()).key().equals(row.phone())
                || (flow != null
                        && !row.binding()
                                .startsWith(StartPhoneVerification.flowKey("CHANGE", flow.toLowerCase(Locale.ROOT)))))
            throw ACC_CODE_NOT_VERIFIED.failure();
        consume(input.verification());
    }

    private void consume(String id) {
        if (jdbc.sql("""
            UPDATE phone_challenge SET used_at=clock_timestamp() WHERE challenge_id=? AND expires_at>clock_timestamp()
            """).param(id).update() != 1) throw ACC_CODE_NOT_VERIFIED.failure();
    }

    private FirstLoginProofs.Identity save(
            String user, String number, SignupPhones.Phone phone, PhoneHandover.Plan plan, Instant at) {
        var identity = jdbc.sql(
                        "SELECT name_cipher,birth_date_cipher FROM citizen_profile WHERE account_id=? AND name_cipher IS NOT NULL AND birth_date_cipher IS NOT NULL")
                .param(user)
                .query((r, n) -> new FirstLoginProofs.Identity(
                        number,
                        data.open("citizen_profile", user, "name_cipher", r.getBytes(1)),
                        data.open("citizen_profile", user, "birth_date_cipher", r.getBytes(2))))
                .optional()
                .orElseThrow(ACC_PHONE_UNAVAILABLE::failure);
        long latestName = data.version("identity"), latestBirth = data.version("birth-date");
        long name = plan.nameKey() == null ? latestName : plan.nameKey();
        long birth = plan.birthKey() == null ? latestBirth : plan.birthKey();
        // 원천과 같은 버전으로 DB가 먼저 검증하고, 소유자 이전이 끝나면 최신 버전으로 갱신한다.
        if (jdbc.sql("""
            UPDATE citizen_profile SET phone_key=?,phone_key_version=?,phone_cipher=?,verified_at=?,phone_detached_at=NULL,
              identity_key_source='PHONE_NAME',identity_key=?,identity_key_version=?,birth_date_key=?,birth_date_key_version=?
            WHERE account_id=?
            """)
                        .params(
                                phone.key(),
                                phone.version(),
                                data.seal("citizen_profile", user, "phone_cipher", number),
                                Timestamp.from(at),
                                data.digest(
                                        "identity",
                                        name,
                                        "PHONE_NAME",
                                        number,
                                        AccountInputs.identityName(identity.name())),
                                name,
                                data.digest("birth-date", birth, "PHONE_BIRTH_DATE", number, identity.birth()),
                                birth,
                                user)
                        .update()
                != 1) throw ACC_PHONE_UNAVAILABLE.failure();
        return identity;
    }
}
