package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.*;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.persistence.idempotency.*;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-33 시민 계정 복구(API-ACC-83) */
@Service
@RequiredArgsConstructor
public class RecoverCitizenAccount {
    private static final String API = "API-ACC-83";
    private final IdempotentExecutor idem;
    private final JsonMapper json;
    private final PhoneChange change;
    private final SessionStore sessions;
    private final SessionTermination termination;
    private final RecoveryCodes codes;
    private final JdbcClient jdbc;
    private final SmsInstallation installation;
    private final RecoveryOwner owner;
    private final Passwords passwords;
    private final TransactionTemplate tx;

    public record Command(
            String previousPhone,
            String newPhone,
            String verificationId,
            @Nullable String socialProof,
            @Nullable String recoveryCode,
            @Nullable String currentPassword,
            @Nullable String newPassword) {
        @Override
        public String toString() {
            return "Recovery[redacted]";
        }

        Command validated() {
            if ((socialProof == null) == (recoveryCode == null)
                    || (socialProof != null && socialProof.isBlank())
                    || (recoveryCode != null && recoveryCode.isBlank())
                    || (currentPassword == null && newPassword == null)
                    || (currentPassword != null && (currentPassword.isBlank() || currentPassword.length() > 64)))
                throw ACC_INVALID_REQUEST.failure();
            if (newPassword != null) AccountInputs.password(newPassword);
            return new Command(
                    AccountInputs.phone(previousPhone),
                    AccountInputs.phone(newPhone),
                    CheckLookupPhone.requestId(verificationId),
                    socialProof,
                    recoveryCode,
                    currentPassword,
                    newPassword);
        }
    }

    public record Result(String result, @Nullable String recoveryCode, boolean isMigrationLinked) {
        @Override
        public String toString() {
            return "Recovered[redacted]";
        }
    }

    public Result execute(@Nullable String key, Command command) {
        if (key == null || key.isBlank() || key.length() > IdempotencyKey.MAX_LENGTH)
            throw ACC_INVALID_REQUEST.failure();
        var input = command.validated();
        if (input.previousPhone().equals(input.newPhone())) throw ACC_INVALID_REQUEST.failure();
        // 공개 경로에서는 로그인 헤더를 쓰지 않는다. 번호가 바뀐 뒤에도 같은 Gateway 요청을 찾는다.
        var request = IdempotencyKey.of(key, RequestActor.service(ServiceModule.GATEWAY.central()), null, Map.of());
        installation.accept(input.verificationId(), SmsInstallation.Step.RECOVERY, key);
        var stored = idem.find(API, request, command);
        if (stored.isPresent()) return result(stored.get(), null);
        try {
            var before = verify(input);
            tx.executeWithoutResult(s -> change.verifyRecovery(input, before.socialFlow()));
            var next = input.newPassword();
            return recover(request, command, input, before, next == null ? null : passwords.hash(next));
        } catch (BusinessException failure) {
            // 먼저 온 요청이 최초 조회와 소유자 대조 사이에 기존 번호·증빙을 교체했을 수 있다.
            var replay = idem.find(API, request, command);
            if (replay.isPresent()) return result(replay.get(), null);
            throw failure;
        }
    }

    private Result recover(
            IdempotencyKey key,
            Command command,
            Command input,
            RecoveryOwner.Identity before,
            @Nullable String passwordHash) {
        String user = before.account();
        for (int attempt = 0; attempt < 3; attempt++) {
            var snapshot = sessions.find(user, false).orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
            boolean ready = snapshot.sessionId() == null || termination.prepare(snapshot);
            var first = new AtomicReference<String>();
            try {
                var response = idem.execute(API, key, command, () -> {
                    var locked = change.lockRecovery(user, input.newPhone());
                    owner.recheck(input, before);
                    if (!ready || locked.state().recordNo() != snapshot.recordNo()) throw new Retry();
                    var outcome = change.recover(locked, input, before.socialFlow());
                    replaceCredentials(user, passwordHash, input.recoveryCode() != null);
                    // 멱등 응답은 코드가 없는 결과만 저장한다. 원문은 최초 커밋을 마친 호출에만 준다.
                    first.set(codes.issue(user));
                    return IdempotentResponse.confirmed(200, outcome);
                });
                return result(response, first.get());
            } catch (Retry retry) {
                // 세션 복구가 순번을 바꿨으면 기존 거래를 되돌리고 최신 세션으로 다시 준비한다.
            }
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private Result result(IdempotentResponse response, @Nullable String code) {
        var body = json.convertValue(response.body(), PhoneChange.Result.class);
        return new Result(body.result(), code, body.isMigrationLinked());
    }

    private void replaceCredentials(String user, @Nullable String passwordHash, boolean usedCode) {
        if (passwordHash != null)
            jdbc.sql("UPDATE account SET password_hash=? WHERE account_id=?")
                    .params(passwordHash, user)
                    .update();
        if (usedCode) codes.use(user);
        else codes.revoke(user);
        jdbc.sql("DELETE FROM security_ticket WHERE account_id=?").param(user).update();
        jdbc.sql("DELETE FROM social_ticket WHERE account_id=? AND purpose<>'UNLINK'")
                .param(user)
                .update();
        jdbc.sql("""
            UPDATE signup_proof SET status='INVALID',pending_cipher=NULL
             WHERE account_id=? AND status='ISSUED'
            """).param(user).update();
        jdbc.sql("""
            UPDATE phone_challenge SET invalidated_at=clock_timestamp(),message_cipher=NULL
             WHERE account_id=? AND used_at IS NULL AND invalidated_at IS NULL
            """).param(user).update();
    }

    private static final class Retry extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    RecoveryOwner.Identity verify(Command input) {
        var before = tx.execute(s -> owner.lock(input));
        // 비밀번호 연산 중에는 번호와 계정 잠금을 점유하지 않는다.
        var current = input.currentPassword();
        if (current != null && !passwords.matches(current, before.passwordHash()))
            throw ACC_CODE_NOT_VERIFIED.failure();
        return before;
    }
}
