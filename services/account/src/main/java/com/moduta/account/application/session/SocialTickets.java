package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import java.sql.Timestamp;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결. 원문은 응답할 때만 사용한다. */
@Component
@RequiredArgsConstructor
class SocialTickets {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final PersonalData data;

    record Link(String subject, Instant linkedAt) {}

    record Ticket(
            String provider,
            @Nullable String owner,
            Instant started,
            Instant expires,
            @Nullable Link link) {}

    Instant create(String token, String purpose, String provider, @Nullable CurrentUser user, @Nullable Link link) {
        Instant now = time.now();
        cleanExpired(now);
        Instant end = now.plusSeconds(300);
        jdbc.sql("""
        INSERT INTO social_ticket(ticket_hash,purpose,provider,account_id,session_id,subject_key,linked_at,created_at,expires_at)
        VALUES (?,?,?,?,?,?,?,?,?)
        """)
                .params(AccountInputs.digest(token), purpose, provider)
                .param(user == null ? null : user.userId())
                .param(user == null ? null : user.sessionId())
                .param(link == null ? null : link.subject())
                .param(link == null ? null : Timestamp.from(link.linkedAt()))
                .param(Timestamp.from(now))
                .param(Timestamp.from(end))
                .update();
        return end;
    }

    private void cleanExpired(Instant now) {
        jdbc.sql("""
            DELETE FROM social_ticket WHERE ticket_hash IN (
             SELECT ticket_hash FROM social_ticket WHERE expires_at<=? ORDER BY expires_at LIMIT 100 FOR UPDATE SKIP LOCKED)
            """).param(Timestamp.from(now)).update();
    }

    Ticket take(String token, String purpose, @Nullable CurrentUser user) {
        var now = Timestamp.from(time.now());
        // 일치할 때만 한 요청이 소비한다. 외부 호출 전 커밋하여 제공자 오류 뒤에도 재사용할 수 없다.
        return jdbc.sql("""
        DELETE FROM social_ticket WHERE ticket_hash=? AND purpose=? AND expires_at>?
        AND account_id IS NOT DISTINCT FROM ? AND session_id IS NOT DISTINCT FROM ?
        RETURNING provider,created_at,expires_at,subject_key,linked_at
        """)
                .params(AccountInputs.digest(token), purpose, now)
                .param(user == null ? null : user.userId())
                .param(user == null ? null : user.sessionId())
                .query((r, n) -> new Ticket(
                        r.getString(1),
                        user == null ? null : user.userId(),
                        r.getTimestamp(2).toInstant(),
                        r.getTimestamp(3).toInstant(),
                        r.getTimestamp(5) == null
                                ? null
                                : new Link(r.getString(4), r.getTimestamp(5).toInstant())))
                .optional()
                .orElseThrow(() -> {
                    if (user != null
                            && "LINK".equals(purpose)
                            && jdbc.sql("""
                         SELECT EXISTS(SELECT FROM social_ticket t WHERE ticket_hash=? AND purpose='LINK'
                         AND account_id=? AND expires_at>? AND NOT EXISTS (
                           SELECT FROM login_session s WHERE s.account_id=t.account_id AND s.session_id=t.session_id))
                         """)
                                    .params(AccountInputs.digest(token), user.userId(), now)
                                    .query(Boolean.class)
                                    .single()) return ACC_ACCOUNT_NOT_ACTIVE.failure();
                    return ACC_SOCIAL_AUTH_INVALID.failure();
                });
    }

    void requireCurrent(Ticket ticket, String subject) {
        if (!time.now().isBefore(ticket.expires())
                || jdbc.sql("""
         SELECT EXISTS(SELECT FROM social_ticket WHERE purpose='UNLINK' AND provider=? AND (subject_key=? OR account_id=?)
           AND created_at>=?)
         """)
                        .params(ticket.provider(), subject)
                        .param(ticket.owner())
                        .param(Timestamp.from(ticket.started()))
                        .query(Boolean.class)
                        .single()) throw ACC_SOCIAL_AUTH_INVALID.failure();
    }

    void revoke(String account, String provider, String subject) {
        jdbc.sql("DELETE FROM social_ticket WHERE account_id=? AND provider=? AND purpose<>'UNLINK'")
                .params(account, provider)
                .update();
        jdbc.sql("DELETE FROM security_ticket WHERE account_id=? AND provider=?")
                .params(account, provider)
                .update();
        Instant now = time.now();
        // 로그인 인가 시점에는 회원을 알 수 없다. 이미 제공자 응답을 기다리는 요청도 이 시각과 대조한다.
        jdbc.sql("""
          INSERT INTO social_ticket(ticket_hash,purpose,provider,account_id,subject_key,created_at,expires_at)
          VALUES (?,'UNLINK',?,?,?,?,?)
          """)
                .params(
                        AccountInputs.digest(data.randomToken(32)),
                        provider,
                        account,
                        subject,
                        Timestamp.from(now),
                        Timestamp.from(now.plusSeconds(300)))
                .update();
    }
}
