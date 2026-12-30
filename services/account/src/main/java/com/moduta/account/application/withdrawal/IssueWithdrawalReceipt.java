package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.*;

/** F-ACC-09 시민 회원 탈퇴 E4. API-ACC-76은 접수 기록을 만들지 않는다. */
@Service
@RequiredArgsConstructor
public class IssueWithdrawalReceipt {
    private final SessionStore sessions;
    private final DatabaseTime time;
    private final WithdrawalReceipts receipts;

    public record Result(String receipt, Instant expiresAt) {
        @Override
        public String toString() {
            return "Receipt[redacted]";
        }
    }

    public Result execute(CurrentUser user) {
        try {
            var state = sessions.find(user.userId(), false).orElseThrow(ACC_ACCOUNT_NOT_ACTIVE::failure);
            var now = time.now();
            requireCurrent(user, state, now);
            return new Result(receipts.issue(user.userId(), now), now.plus(WithdrawalReceipts.WINDOW));
        } catch (DataAccessException failure) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }

    static void requireCurrent(CurrentUser user, SessionState state, Instant now) {
        if (!"CITIZEN".equals(state.roleCode())
                || !"ACTIVE".equals(state.status())
                || !"NORMAL".equals(state.type())
                || user.sessionId() == null
                || user.sessionVersion() == null
                || !"VALID"
                        .equals(state.check(user.sessionId(), user.sessionVersion(), now)
                                .result())) throw ACC_ACCOUNT_NOT_ACTIVE.failure();
    }
}
