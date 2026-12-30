package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.signup.PhoneChange;
import com.moduta.account.domain.*;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.persistence.idempotency.*;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-32 시민 전화번호 변경(API-ACC-82) */
@Service
@RequiredArgsConstructor
public class ChangeCitizenPhone {
    private final IdempotentExecutor idem;
    private final JsonMapper json;
    private final SessionStore sessions;
    private final SocialAccounts accounts;
    private final SecurityTickets tickets;
    private final SessionTermination termination;
    private final PhoneChange change;

    public record Command(String newPhone, String verificationId, String reauthProof) {
        @Override
        public String toString() {
            return "ChangeCitizenPhone[redacted]";
        }
    }

    public PhoneChange.Result execute(CurrentUser user, IdempotencyKey key, Command command) {
        var input = change.input(command.newPhone(), command.verificationId(), command.reauthProof());
        for (int attempt = 0; attempt < 3; attempt++) {
            // 성공 응답을 잃었을 때는 최초 변경으로 이미 세션이 끝났을 수 있다.
            var replay = idem.find("API-ACC-82", key, command);
            if (replay.isPresent()) return result(replay.get());
            var before = sessions.find(user.userId(), false).orElseThrow(ACC_ACCOUNT_NOT_ACTIVE::failure);
            boolean prepare = before.sessionId() != null
                    && before.sessionId().equals(user.sessionId())
                    && "ACTIVE".equals(before.status())
                    && !change.sameNumber(user.userId(), input);
            boolean ready = !prepare || termination.prepare(before);
            try {
                return result(idem.execute("API-ACC-82", key, command, () -> {
                    var locked = change.lock(user.userId(), input, false);
                    if (locked.state().credentialVersion() != before.credentialVersion())
                        throw ACC_PHONE_UNAVAILABLE.failure();
                    var state = accounts.lock(user, true);
                    if (!locked.same() && (!prepare || !ready || before.recordNo() != state.recordNo()))
                        throw new Retry();
                    var social =
                            tickets.consume("REAUTH", command.reauthProof(), "CHANGE", user, state.credentialVersion());
                    var response = change.confirm(locked, input, social == null ? null : social.flow());
                    return IdempotentResponse.confirmed(200, response);
                }));
            } catch (Retry retry) {
                // Redis 준비 중 세션 복구로 기록 순번이 바뀌면 최신 원본으로 다시 준비한다.
            }
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private static final class Retry extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private PhoneChange.Result result(IdempotentResponse response) {
        return json.convertValue(response.body(), PhoneChange.Result.class);
    }
}
