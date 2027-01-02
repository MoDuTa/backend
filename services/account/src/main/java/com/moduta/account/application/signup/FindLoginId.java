package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-36 시민 아이디 찾기. 최종 대조 실패도 소비하고 확인 장애는 롤백한다. */
@Service
@RequiredArgsConstructor
public class FindLoginId {
    private final JdbcClient jdbc;
    private final SmsInstallation installation;
    private final SignupPhones phones;
    private final PersonalData data;
    private final LoginAudit audit;
    private final TransactionTemplate tx;

    public record Command(String phone, String verificationId, String name, String birthDate) {
        @Override
        public String toString() {
            return "Command[redacted]";
        }
    }

    public record Result(String result, @Nullable String loginId) {
        @Override
        public String toString() {
            return result;
        }
    }

    private record Verification(
            String key,
            long version,
            String binding,
            @Nullable String account,
            long credentials,
            Instant used) {}

    private record Identity(
            String phone,
            long phoneVersion,
            @Nullable String name,
            long nameVersion,
            @Nullable String birth,
            long birthVersion) {}

    private record Owner(String status, @Nullable String loginId, Identity identity) {}

    public Result execute(Command command) {
        String phone = AccountInputs.phone(command.phone());
        String id = CheckLookupPhone.requestId(command.verificationId());
        String name = AccountInputs.identityName(command.name());
        String birth = AccountInputs.birthDate(command.birthDate());
        try {
            installation.accept(id, SmsInstallation.Step.FIND_ID, "");
        } catch (BusinessException e) {
            if (e.getErrorCode() == ACC_CODE_NOT_VERIFIED) throw noMatch();
            throw e;
        }
        var result = tx.<Optional<Result>>execute(s -> {
            var current = phones.lock(phone);
            var proof = jdbc.sql("""
                UPDATE phone_challenge SET used_at=clock_timestamp()
                WHERE challenge_id=? AND purpose='FIND_ID' AND verified_at IS NOT NULL
                  AND used_at IS NULL AND invalidated_at IS NULL AND expires_at>clock_timestamp()
                RETURNING phone_key,phone_key_version,binding_hash,account_id,credential_version,used_at
                """)
                    .param(id)
                    .query((r, n) -> new Verification(
                            r.getString(1),
                            r.getLong(2),
                            r.getString(3),
                            r.getString(4),
                            r.getLong(5),
                            r.getTimestamp(6).toInstant()))
                    .optional()
                    .orElse(null);
            if (proof == null
                    || proof.account() == null
                    || !phones.atVersion(phone, proof.version()).key().equals(proof.key())
                    || !AccountInputs.digest("FIND_ID/" + id + "/" + proof.key())
                            .equals(proof.binding())) return Optional.empty();
            var owner = jdbc.sql("""
                SELECT a.status,a.login_id,p.phone_key,p.phone_key_version,p.identity_key,p.identity_key_version,
                       p.birth_date_key,p.birth_date_key_version
                FROM account a JOIN citizen_profile p USING(account_id)
                WHERE a.account_id=? AND a.role_code='CITIZEN' AND a.credential_version=?
                  AND p.phone_key=? AND p.phone_key_version=? AND (a.status='FIRST_LOGIN'
                      OR (a.status='ACTIVE' AND p.verified_at IS NOT NULL))
                FOR UPDATE OF a,p
                """)
                    .params(proof.account(), proof.credentials(), current.key(), current.version())
                    .query((r, n) -> new Owner(
                            r.getString(1),
                            r.getString(2),
                            new Identity(
                                    r.getString(3),
                                    r.getLong(4),
                                    r.getString(5),
                                    r.getLong(6),
                                    r.getString(7),
                                    r.getLong(8))))
                    .optional()
                    .orElse(null);
            if (owner == null) return Optional.empty();
            if (owner.status().equals("FIRST_LOGIN")) {
                return matchesRegistration(proof.account(), phone, name, birth)
                        ? Optional.of(new Result("FIRST_LOGIN_REQUIRED", null))
                        : Optional.empty();
            }
            var identity = owner.identity();
            if (identity.name() == null || identity.birth() == null || !matches(identity, phone, name, birth))
                return Optional.empty();
            audit.changed("LOGIN_ID_LOOKUP", proof.account(), "CITIZEN", proof.account(), null, proof.used());
            return Optional.of(new Result("FOUND", owner.loginId()));
        });
        return result.orElseThrow(FindLoginId::noMatch);
    }

    private static BusinessException noMatch() {
        return new BusinessException(ACC_CODE_NOT_VERIFIED, "일치하는 계정이 없습니다.");
    }

    private boolean matchesRegistration(String account, String phone, String name, String birth) {
        var rows = jdbc.sql("""
            SELECT m.phone_key,m.phone_key_version,m.identity_key,m.identity_key_version,m.birth_date_key,m.birth_date_key_version
            FROM migration_request r JOIN LATERAL registration_match(r) m ON m.tenant_id=r.tenant_id
            JOIN migration_source s ON s.tenant_id=r.tenant_id AND s.source_id=r.source_id AND s.account_id=r.account_id
            JOIN migration_check c ON c.tenant_id=m.tenant_id AND c.check_id=m.check_id
            JOIN migration_agency g ON g.tenant_id=c.tenant_id AND g.legacy_org_id=c.legacy_org_id
            JOIN tenant_followup f ON f.tenant_id=r.tenant_id
            WHERE r.account_id=? AND r.status='REGISTERED' AND r.original_request_id IS NULL
              AND r.hold_reason IS NULL AND r.first_login_completed_at IS NULL AND NOT s.is_closed
              AND m.result='CLEAR' AND c.status='DONE' AND f.ended_at IS NULL AND f.is_ready_confirmed
              AND migration_link_allowed(f.service_opened_at,s.retention_years,clock_timestamp())
                  AND (g.retention_until>clock_timestamp() OR (g.retention_until IS NULL AND f.service_opened_at IS NULL))
              AND (m.identity_key IS NOT NULL OR m.birth_date_key IS NOT NULL)
            """)
                .param(account)
                .query((r, n) -> new Identity(
                        r.getString(1), r.getLong(2), r.getString(3), r.getLong(4), r.getString(5), r.getLong(6)))
                .list();
        boolean found = false;
        for (var row : rows) found |= matches(row, phone, name, birth);
        return found;
    }

    private boolean matches(Identity row, String phone, String name, String birth) {
        boolean samePhone = row.phone().equals(data.digest("phone", row.phoneVersion(), phone));
        boolean sameName = row.name() == null
                || row.name().equals(data.digest("identity", row.nameVersion(), "PHONE_NAME", phone, name));
        boolean sameBirth = row.birth() == null
                || row.birth().equals(data.digest("birth-date", row.birthVersion(), "PHONE_BIRTH_DATE", phone, birth));
        return samePhone && sameName && sameBirth;
    }
}
