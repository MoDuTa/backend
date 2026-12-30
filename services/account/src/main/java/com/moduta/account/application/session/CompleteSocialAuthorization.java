package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.SocialProvider;
import com.moduta.account.application.session.StartSocialAuthorization.Purpose;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.user.CurrentUser;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결. 제공자를 호출하는 동안 DB 잠금을 잡지 않는다. */
@Service
@RequiredArgsConstructor
public class CompleteSocialAuthorization {
    private final SocialProvider client;
    private final SocialTickets tickets;
    private final SocialAccounts accounts;
    private final PersonalData data;
    private final LoginCitizen login;
    private final TransactionTemplate tx;
    private final JdbcClient jdbc;

    public record Command(
            String authorizationId, String code, @Nullable Boolean isAutoLogin) {
        @Override
        public String toString() {
            return "Callback[redacted]";
        }
    }

    public record Connection(String result, String provider) {}

    public record Proof(String reauthProof, Instant expiresAt) {
        @Override
        public String toString() {
            return "Proof[redacted]";
        }
    }

    public Object execute(Purpose purpose, Command c, @Nullable CurrentUser user) {
        if (c.authorizationId() == null || c.authorizationId().isBlank()) throw ACC_SOCIAL_AUTH_INVALID.failure();
        if (purpose == Purpose.LOGIN && c.isAutoLogin() == null) throw ACC_INVALID_REQUEST.failure();
        var ticket = tx.execute(s -> tickets.take(c.authorizationId(), purpose.name(), user));
        if (c.code() == null || c.code().isBlank()) throw ACC_SOCIAL_AUTH_INVALID.failure();
        String id = client.subject(ticket.provider(), c.authorizationId(), c.code());
        String subject = data.digest("social", 1, ticket.provider(), id);
        return switch (purpose) {
            case LOGIN -> login(ticket, subject, Boolean.TRUE.equals(c.isAutoLogin()));
            case LINK -> tx.execute(s -> connect(Objects.requireNonNull(user), ticket, subject));
            case WITHDRAWAL -> tx.execute(s -> issueProof(Objects.requireNonNull(user), ticket, subject));
        };
    }

    private LoginCitizen.Result login(SocialTickets.Ticket ticket, String subject, boolean autoLogin) {
        var credential = jdbc.sql("""
        SELECT a.account_id,a.credential_version FROM social_link l JOIN account a USING(account_id)
         WHERE l.provider=? AND l.subject_key=? AND a.role_code='CITIZEN'
        """)
                .params(ticket.provider(), subject)
                .query((r, n) -> new SessionStore.Credential(r.getString(1), "", r.getLong(2)))
                .optional();
        tickets.requireCurrent(ticket, subject);
        if (credential.isEmpty()) return new LoginCitizen.Result("NOT_LINKED", null, null, null);
        var verified = credential.get();
        try {
            return login.login(verified, autoLogin, () -> {
                var link = accounts.link(verified.accountId(), ticket.provider())
                        .orElseThrow(ACC_SOCIAL_AUTH_INVALID::failure);
                if (!link.subject().equals(subject) || link.linkedAt().isAfter(ticket.started()))
                    throw ACC_SOCIAL_AUTH_INVALID.failure();
                tickets.requireCurrent(ticket, subject);
            });
        } catch (BusinessException ex) {
            if (ex.getErrorCode() == ACC_CREDENTIAL_CHANGED) throw ACC_SESSION_NOT_ISSUED.failure();
            throw ex;
        }
    }

    private Connection connect(CurrentUser user, SocialTickets.Ticket ticket, String subject) {
        String provider = ticket.provider();
        accounts.lock(user, true);
        var existing = accounts.link(user.userId(), provider);
        if (existing.isPresent()) {
            tickets.requireCurrent(ticket, subject);
            if (!existing.get().subject().equals(subject)) throw ACC_SOCIAL_LINK_EXISTS.failure();
            return new Connection("ALREADY_LINKED", provider);
        }
        int count = jdbc.sql("""
        INSERT INTO social_link(provider,subject_key,account_id,created_at) VALUES (?,?,?,clock_timestamp())
        ON CONFLICT DO NOTHING
        """).params(provider, subject, user.userId()).update();
        // 다른 회원이 같은 식별자를 해제하는 중이면 유일 제약 대기 이후의 해제 기록까지 확인한다.
        tickets.requireCurrent(ticket, subject);
        if (count == 0) throw ACC_SOCIAL_LINKED_TO_OTHER.failure();
        accounts.changed(user.userId(), "SOCIAL_LINKED");
        return new Connection("LINKED", provider);
    }

    private Proof issueProof(CurrentUser user, SocialTickets.Ticket ticket, String subject) {
        accounts.lock(user, false);
        tickets.requireCurrent(ticket, subject);
        accounts.requireIdentity(user.userId(), ticket, subject);
        var proof = data.randomToken(32);
        return new Proof(proof, tickets.create(proof, "PROOF", ticket.provider(), user, ticket.link()));
    }
}
