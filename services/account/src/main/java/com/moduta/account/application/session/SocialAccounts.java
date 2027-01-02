package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.application.signup.AccountSecurityNotice;
import com.moduta.account.domain.*;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-27 시민 소셜 계정 연결, F-ACC-32~34 재인증과 복구 코드 재발급. 계정 행을 먼저 잠근 뒤 로그인 수단을 확인한다. */
@Component
@RequiredArgsConstructor
class SocialAccounts {
    private final SessionStore sessions;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final DatabaseTime time;
    private final LoginAudit audit;
    private final AccountSecurityNotice notices;
    private final BusinessNumbers numbers;

    static void provider(String provider) {
        if (!"KAKAO".equals(provider) && !"NAVER".equals(provider)) throw ACC_INVALID_REQUEST.failure();
    }

    SessionState lock(CurrentUser user, boolean recent) {
        return current(user, recent, true);
    }

    void requireRecentSession(CurrentUser user) {
        current(user, true, false);
    }

    private SessionState current(CurrentUser user, boolean recent, boolean lock) {
        var state = sessions.find(user.userId(), lock).orElseThrow(ACC_ACCOUNT_NOT_ACTIVE::failure);
        var now = time.now();
        if (user.sessionId() == null
                || user.sessionVersion() == null
                || !"NORMAL".equals(state.type())
                || !"VALID"
                        .equals(state.check(user.sessionId(), user.sessionVersion(), now)
                                .result())) throw ACC_ACCOUNT_NOT_ACTIVE.failure();
        if (recent) {
            var login = jdbc.sql("SELECT login_at FROM login_session WHERE account_id=? AND session_id=?")
                    .params(user.userId(), user.sessionId())
                    .query((rs, n) -> rs.getTimestamp(1).toInstant())
                    .optional()
                    .orElseThrow(ACC_ACCOUNT_NOT_ACTIVE::failure);
            if (now.isAfter(login.plusSeconds(600))) throw ACC_RECENT_LOGIN_REQUIRED.failure();
        }
        return state;
    }

    Optional<SocialTickets.Link> link(String account, String provider) {
        return jdbc.sql("SELECT subject_key,created_at FROM social_link WHERE account_id=? AND provider=? FOR UPDATE")
                .params(account, provider)
                .query((r, n) ->
                        new SocialTickets.Link(r.getString(1), r.getTimestamp(2).toInstant()))
                .optional();
    }

    void changed(String id, String action) {
        var now = clock.instant();
        audit.changed(action, id, "CITIZEN", id, null, now);
        notices.notifyOwner(id, numbers.next(), now, action);
    }

    void requireIdentity(String account, SocialTickets.Ticket ticket, String subject) {
        var current = link(account, ticket.provider()).orElseThrow(ACC_SOCIAL_IDENTITY_MISMATCH::failure);
        if (!current.equals(ticket.link()) || !current.subject().equals(subject))
            throw ACC_SOCIAL_IDENTITY_MISMATCH.failure();
    }
}
