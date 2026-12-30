package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.domain.*;
import java.sql.Timestamp;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-30 이관 회원 첫 로그인 아이디·비밀번호 설정과 정상 전환 */
@Service
@RequiredArgsConstructor
public class CompleteFirstLogin {
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final FirstLoginProofs proofs;
    private final FirstLoginRegistrations registrations;
    private final SignupAccounts accounts;
    private final Passwords passwords;

    public record Command(String firstLoginProof, String loginId, String newPassword) {
        @Override
        public String toString() {
            return "Command[redacted]";
        }
    }

    public record Result(String result, @Nullable String recoveryCode) {
        @Override
        public String toString() {
            return result;
        }
    }

    public Result execute(Command command) {
        var login = AccountInputs.login(command.loginId());
        AccountInputs.password(command.newPassword());
        try {
            // 마지막 등록의 만료 정리는 진행 불가 응답보다 먼저 커밋한다.
            return tx.execute(s -> complete(command, login)).orElseThrow(ACC_FIRST_LOGIN_UNAVAILABLE::failure);
        } catch (DataAccessException e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }

    private Optional<Result> complete(Command command, String login) {
        var proof = proofs.lock(command.firstLoginProof());
        if (proof.active()) return Optional.of(new Result("ALREADY_ACTIVE", null));
        String user = proof.user();
        var applicationId = proof.request();
        if (applicationId == null
                || !jdbc.sql("""
            SELECT EXISTS(SELECT FROM first_login_application WHERE account_id=? AND signup_request_id=?
                AND flow_id=? AND status='APPROVED' FOR UPDATE)
            """)
                        .params(user, applicationId, proof.flow())
                        .query(Boolean.class)
                        .single()) throw ACC_CONSENT_NOT_APPROVED.failure();
        var at = proof.now();
        var input = proofs.identity(proof);
        var decision = registrations.inspect(user, input, at, true);
        if (decision.denial() != null) return Optional.empty();
        registrations.profile(user, input, at, false);
        registrations.hold(user, decision, at);
        var hash = passwords.hash(command.newPassword());
        try {
            if (jdbc.sql("""
                UPDATE account SET status='ACTIVE',login_id=?,password_hash=?,joined_at=?,
                  state_version=state_version+1,credential_version=credential_version+1
                WHERE account_id=? AND status='FIRST_LOGIN'
                """).params(login, hash, Timestamp.from(at), user).update() != 1)
                throw ACC_FIRST_LOGIN_UNAVAILABLE.failure();
        } catch (DuplicateKeyException e) {
            throw ACC_LOGIN_ID_TAKEN.failure();
        }
        registrations.complete(user, decision, at);
        registrations.profile(user, input, at, true);
        jdbc.sql("UPDATE signup_proof SET status='USED',pending_cipher=NULL WHERE proof_hash=? AND status='IN_USE'")
                .param(proof.hash())
                .update();
        jdbc.sql("UPDATE first_login_application SET status='COMPLETED' WHERE account_id=? AND signup_request_id=?")
                .params(user, applicationId)
                .update();
        return Optional.of(new Result("COMPLETED", accounts.issueRecoveryCode(user, at, "FIRST_LOGIN_COMPLETED")));
    }
}
