package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구, F-ACC-34 복구 코드 재발급. */
@Component
@RequiredArgsConstructor
class SecurityTickets {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final PersonalData data;
    private final SocialAccounts accounts;

    record Authorization(String provider, String purpose, String flow, String hash, Instant started, Instant expires) {
        SocialTickets.Ticket ticket() {
            return new SocialTickets.Ticket(provider, null, started, expires, null);
        }
    }

    record Social(String flow, String provider, SocialTickets.Link link) {}

    record Proof(String value, Instant expiresAt) {
        @Override
        public String toString() {
            return "Proof[redacted]";
        }
    }

    static void validatePurpose(String purpose, boolean allowRecovery) {
        if (!"CHANGE".equals(purpose) && !"REISSUE".equals(purpose) && !(allowRecovery && "RECOVERY".equals(purpose)))
            throw ACC_INVALID_REQUEST.failure();
    }

    static void requireId(String id) {
        if (id == null || !id.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
            throw ACC_INVALID_REQUEST.failure();
    }

    private Instant prepare() {
        jdbc.sql("""
            DELETE FROM security_ticket WHERE ticket_hash IN (
                SELECT ticket_hash FROM security_ticket WHERE expires_at<=clock_timestamp()
                ORDER BY expires_at LIMIT 100 FOR UPDATE SKIP LOCKED)
            """).update();
        return time.now();
    }

    void start(String id, String state, String provider, String purpose, String flow, String hash) {
        Instant now = prepare();
        jdbc.sql("""
            INSERT INTO security_ticket(ticket_hash,stage,provider,purpose,flow_id,authorization_hash,created_at,expires_at)
            VALUES (?,'AUTH',?,?,?,?,?,?)
            """)
                .params(
                        AccountInputs.digest(id + "|" + state),
                        provider,
                        purpose,
                        flow,
                        hash,
                        Timestamp.from(now),
                        Timestamp.from(now.plusSeconds(300)))
                .update();
    }

    Authorization takeAuthorization(String id, String state) {
        return jdbc.sql("""
            DELETE FROM security_ticket WHERE ticket_hash=? AND stage='AUTH' AND expires_at>clock_timestamp()
            RETURNING provider,purpose,flow_id,authorization_hash,created_at,expires_at
            """)
                .param(AccountInputs.digest(id + "|" + state))
                .query((r, n) -> new Authorization(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getString(4),
                        r.getTimestamp(5).toInstant(),
                        r.getTimestamp(6).toInstant()))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
    }

    Proof issue(String purpose, String account, long version, @Nullable String session, @Nullable Social social) {
        Instant now = prepare(), expires = now.plusSeconds(600);
        String value = data.randomToken(32);
        jdbc.sql("""
            INSERT INTO security_ticket(ticket_hash,stage,purpose,account_id,credential_version,session_id,
                 flow_id,provider,subject_key,linked_at,created_at,expires_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """)
                .params(AccountInputs.digest(value), session == null ? "SOCIAL" : "REAUTH", purpose, account, version)
                .param(session)
                .param(social == null ? null : social.flow())
                .param(social == null ? null : social.provider())
                .param(social == null ? null : social.link().subject())
                .param(social == null ? null : Timestamp.from(social.link().linkedAt()))
                .params(Timestamp.from(now), Timestamp.from(expires))
                .update();
        return new Proof(value, expires);
    }

    // 계정 잠금 뒤에 호출한다. 다음 작업이 실패하면 증표 소비도 함께 되돌린다.
    @Nullable
    Social consume(String stage, String value, String purpose, CurrentUser user, long version) {
        var row = jdbc.sql("""
            DELETE FROM security_ticket WHERE ticket_hash=? AND stage=? AND purpose=? AND account_id=?
              AND credential_version=? AND session_id IS NOT DISTINCT FROM ? AND expires_at>clock_timestamp()
            RETURNING flow_id,provider,subject_key,linked_at
            """)
                .params(AccountInputs.digest(value), stage, purpose, user.userId(), version)
                .param("SOCIAL".equals(stage) ? null : user.sessionId())
                .query((r, n) -> r.getString(2) == null
                        ? java.util.Optional.<Social>empty()
                        : java.util.Optional.of(new Social(
                                r.getString(1),
                                r.getString(2),
                                new SocialTickets.Link(
                                        r.getString(3), r.getTimestamp(4).toInstant()))))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        row.ifPresent(social -> {
            if (!accounts.link(user.userId(), social.provider())
                    .filter(social.link()::equals)
                    .isPresent()) throw ACC_CODE_NOT_VERIFIED.failure();
        });
        return row.orElse(null);
    }
}
