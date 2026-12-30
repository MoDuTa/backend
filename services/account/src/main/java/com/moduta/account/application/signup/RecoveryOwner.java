package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.signup.RecoverCitizenAccount.Command;
import com.moduta.account.domain.AccountInputs;
import com.moduta.account.domain.PersonalData;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-33 시민 계정 복구. 기존 번호로 대상을 찾고 소유자 증빙을 소비하지 않고 대조한다. */
@Component
@RequiredArgsConstructor
class RecoveryOwner {
    private final SignupPhones phones;
    private final JdbcClient jdbc;
    private final PersonalData data;

    record Identity(
            String account,
            long credentialVersion,
            long stateVersion,
            String passwordHash,
            @Nullable String socialFlow) {
        @Override
        public String toString() {
            return "RecoveryOwner[redacted]";
        }
    }

    void recheck(Command input, Identity before) {
        // 확정 거래는 새 번호와 양쪽 계정을 이미 잠갔다. 여기서 옛 번호 잠금을 추가하면 교차 변경과 교착할 수 있다.
        var phone = phones.atVersion(input.previousPhone(), data.version("phone"));
        if (!before.equals(check(input, phone, before.account()))) throw ACC_CODE_NOT_VERIFIED.failure();
    }

    Identity lock(Command input) {
        return check(input, phones.lock(input.previousPhone()), null);
    }

    private Identity check(Command input, SignupPhones.Phone phone, @Nullable String expected) {
        var identity = jdbc.sql("""
                SELECT a.account_id, a.credential_version, a.state_version, a.password_hash
                FROM account a JOIN citizen_profile p USING(account_id)
                WHERE p.phone_key=? AND p.phone_key_version=? AND p.verified_at IS NOT NULL
                  AND (cast(? as varchar) IS NULL OR a.account_id=?) AND a.role_code='CITIZEN' AND a.status='ACTIVE' AND a.password_hash IS NOT NULL
                FOR UPDATE OF a,p
                """)
                .params(phone.key(), phone.version())
                .param(expected)
                .param(expected)
                .query((r, n) -> new Identity(r.getString(1), r.getLong(2), r.getLong(3), r.getString(4), null))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        String social = input.socialProof(), code = input.recoveryCode();
        if (social != null) return checkSocial(identity, social);
        else if (code != null) checkCode(identity.account(), code);
        else throw ACC_INVALID_REQUEST.failure();
        return identity;
    }

    private Identity checkSocial(Identity identity, String proof) {
        // 연결을 해제하고 같은 소셜 계정을 다시 연결한 경우도 이전 증표는 무효다.
        var flow = jdbc.sql("""
                SELECT t.purpose,t.flow_id FROM security_ticket t JOIN social_link l
                  ON l.account_id=t.account_id AND l.provider=t.provider
                 AND l.subject_key=t.subject_key AND l.created_at=t.linked_at
                WHERE t.ticket_hash=? AND t.stage='SOCIAL' AND t.account_id=?
                  AND t.credential_version=? AND least(t.expires_at,t.created_at+interval '10 minutes')>clock_timestamp()
                FOR UPDATE OF t,l
                """)
                .params(AccountInputs.digest(proof), identity.account(), identity.credentialVersion())
                .query((r, n) -> {
                    if (!"RECOVERY".equals(r.getString(1))) throw ACC_INVALID_REQUEST.failure();
                    return r.getString(2).toLowerCase(Locale.ROOT);
                })
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        return new Identity(
                identity.account(),
                identity.credentialVersion(),
                identity.stateVersion(),
                identity.passwordHash(),
                flow);
    }

    private void checkCode(String account, String code) {
        boolean matches = jdbc.sql("""
                SELECT code_id,code_hash_version,code_hash FROM recovery_code
                WHERE account_id=? AND code_hash IS NOT NULL FOR UPDATE
                """)
                .param(account)
                .query((r, n) -> {
                    String expected = data.digest("recovery", r.getLong(2), account, r.getString(1), code);
                    return MessageDigest.isEqual(
                            expected.getBytes(StandardCharsets.US_ASCII),
                            r.getString(3).getBytes(StandardCharsets.US_ASCII));
                })
                .optional()
                .orElse(false);
        if (!matches) throw ACC_CODE_NOT_VERIFIED.failure();
    }
}
