package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.SocialProvider;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-32~34 소셜 재인증 완료(API-ACC-88) */
@Service
@RequiredArgsConstructor
public class CompleteSecurityAuthorization {
    private final SecurityTickets tickets;
    private final SocialTickets socialTickets;
    private final SocialProvider client;
    private final SocialAccounts accounts;
    private final PersonalData data;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public record Command(String authorizationId, String state, String code) {
        @Override
        public String toString() {
            return "Callback[redacted]";
        }
    }

    public record Result(String socialProof, Instant expiresAt) {
        @Override
        public String toString() {
            return "Proof[redacted]";
        }
    }

    public Result execute(Command c) {
        SecurityTickets.requireId(c.authorizationId());
        if (c.state() == null || c.state().isBlank()) throw ACC_INVALID_REQUEST.failure();
        // 일치한 인가는 코드 교환 전에 소비를 확정한다. 취소·장애 후에는 새 인가부터 시작한다.
        var auth = tx.execute(s -> tickets.takeAuthorization(c.authorizationId(), c.state()));
        var start = new StartSecurityAuthorization.Command(auth.provider(), auth.purpose(), auth.flow());
        String url = client.authorizeUrl(auth.provider(), c.state());
        if (!auth.hash().equals(StartSecurityAuthorization.binding(c.authorizationId(), start, c.state(), url)))
            throw ACC_CODE_NOT_VERIFIED.failure();
        if (c.code() == null || c.code().isBlank()) throw ACC_CODE_NOT_VERIFIED.failure();
        try {
            String id = client.subject(auth.provider(), c.state(), c.code());
            String subject = data.digest("social", 1, auth.provider(), id);
            return tx.execute(s -> verify(auth, subject));
        } catch (BusinessException ex) {
            if (ex.getErrorCode() == ACC_SOCIAL_AUTH_INVALID) throw ACC_CODE_NOT_VERIFIED.failure();
            throw ex;
        }
    }

    private Result verify(SecurityTickets.Authorization auth, String subject) {
        var owner = jdbc.sql("""
            SELECT a.account_id,a.credential_version FROM account a JOIN social_link l USING(account_id)
            WHERE l.provider=? AND l.subject_key=? AND a.status='ACTIVE' AND a.role_code='CITIZEN'
            FOR UPDATE OF a
            """)
                .params(auth.provider(), subject)
                .query((r, n) -> new Owner(r.getString(1), r.getLong(2)))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        var link = accounts.link(owner.id(), auth.provider())
                .filter(l -> l.subject().equals(subject) && !l.linkedAt().isAfter(auth.started()))
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        socialTickets.requireCurrent(auth.ticket(), subject);
        var proof = tickets.issue(
                auth.purpose(),
                owner.id(),
                owner.version(),
                null,
                new SecurityTickets.Social(auth.flow(), auth.provider(), link));
        return new Result(proof.value(), proof.expiresAt());
    }

    private record Owner(String id, long version) {}
}
