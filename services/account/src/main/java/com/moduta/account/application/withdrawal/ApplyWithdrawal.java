package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.*;
import com.moduta.account.application.session.*;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.*;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-09 시민 회원 탈퇴. 같은 증표의 재제출은 접수와 재인증을 반복하지 않는다. */
@Service
@RequiredArgsConstructor
public class ApplyWithdrawal {
    private final WithdrawalReceipts receipts;
    private final SessionStore sessions;
    private final SessionTermination termination;
    private final WithdrawalSessions changes;
    private final ConsumeWithdrawalProof social;
    private final Passwords passwords;
    private final LoginAudit audit;
    private final TransactionTemplate tx;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final JdbcClient jdbc;
    private final WithdrawalCheck check;

    public record Verification(
            String type,
            @Nullable String password,
            @Nullable String reauthProof) {
        @Override
        public String toString() {
            return "Verification[redacted]";
        }
    }

    public record Command(
            String receipt,
            @Nullable Verification verification,
            @Nullable Boolean isWithdrawalAgreed,
            @Nullable Boolean isForfeitAgreed) {
        @Override
        public String toString() {
            return "Withdrawal[redacted]";
        }
    }

    public record Result(
            String withdrawalRequestId,
            String status,
            @Nullable String rejectCategory,
            Instant acceptedAt) {}

    private record Intake(Result result, boolean created) {}

    public Result execute(CurrentUser user, Command command) {
        var proof = receipts.verify(command.receipt());
        if (!proof.owner().equals(user.userId())) throw ACC_INVALID_REQUEST.failure();
        Intake intake;
        try {
            intake = submit(user, command, proof);
        } catch (DataAccessException | TransactionException unavailable) {
            throw ACC_RESULT_UNCONFIRMED.failure();
        }
        return intake.created() ? check.first(intake.result()) : intake.result();
    }

    private Intake submit(CurrentUser user, Command command, WithdrawalReceipts.Proof proof) {
        for (int retry = 0; retry < 3; retry++) {
            var before = sessions.find(user.userId(), false).orElseThrow(ACC_ACCOUNT_NOT_ACTIVE::failure);
            var previous = existing(proof);
            if (previous.isPresent()) return new Intake(previous.get(), false);
            var now = time.now();
            if (!now.isBefore(proof.expiresAt())) throw ACC_WITHDRAWAL_RECEIPT_EXPIRED.failure();
            IssueWithdrawalReceipt.requireCurrent(user, before, now);
            if (!termination.prepare(before)) continue;
            var intake = Objects.requireNonNull(
                            tx.execute(s -> Optional.ofNullable(accept(user, command, proof, before.recordNo()))))
                    .orElse(null);
            if (intake != null) return intake;
        }
        return new Intake(existing(proof).orElseThrow(ACC_SESSION_SYNC_FAILED::failure), false);
    }

    private Optional<Result> existing(WithdrawalReceipts.Proof proof) {
        var found = receipts.find(proof);
        if (found.isPresent() && !time.now().isBefore(found.get().acceptedAt().plus(WithdrawalReceipts.WINDOW)))
            throw ACC_WITHDRAWAL_RECEIPT_EXPIRED.failure();
        return found;
    }

    private @Nullable Intake accept(CurrentUser user, Command command, WithdrawalReceipts.Proof proof, long prepared) {
        var state = sessions.find(user.userId(), true).orElseThrow(ACC_ACCOUNT_NOT_ACTIVE::failure);
        var old = existing(proof);
        if (old.isPresent()) return new Intake(old.get(), false);
        if (state.recordNo() != prepared) return null;
        IssueWithdrawalReceipt.requireCurrent(user, state, time.now());
        if (!Boolean.TRUE.equals(command.isWithdrawalAgreed()) || !Boolean.TRUE.equals(command.isForfeitAgreed()))
            throw ACC_CONSENT_REQUIRED.failure();
        verify(user, command.verification());
        var now = time.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (!now.isBefore(proof.expiresAt())) throw ACC_WITHDRAWAL_RECEIPT_EXPIRED.failure();
        IssueWithdrawalReceipt.requireCurrent(user, state, now);
        var id = numbers.next();
        var deadline = now.plusSeconds(8);
        var retryAt = Timestamp.from(deadline.plusSeconds(120));
        jdbc.sql("""
            INSERT INTO withdrawal_request(withdrawal_id,account_id,receipt_hash,receipt_expires_at,accepted_at,
              is_forfeit_agreed,consent_scope,status,rental_lock,billing_lock,first_deadline,first_retry_at,next_check_at)
            VALUES (?,?,?,?,?,true,'R-ACC-07:v1:PASS,MILEAGE,DELAYED_CREDIT,REFUND_RESTORE,PENDING_MIGRATION',
              'PENDING','WAITING','WAITING',?,?,?)
            """)
                .params(
                        id,
                        user.userId(),
                        proof.hash(),
                        Timestamp.from(now.plus(WithdrawalReceipts.WINDOW)),
                        Timestamp.from(now),
                        Timestamp.from(deadline),
                        retryAt,
                        retryAt)
                .update();
        changes.restrict(state, now);
        audit.changed("WITHDRAWAL_ACCEPTED", user.userId(), "CITIZEN", user.userId(), null, now);
        return new Intake(new Result(id, "PENDING", null, now), true);
    }

    private void verify(CurrentUser user, @Nullable Verification v) {
        if (v == null) throw ACC_INVALID_REQUEST.failure();
        if ("PASSWORD".equals(v.type()) && v.reauthProof() == null) {
            String password = v.password();
            if (password == null || password.isBlank() || password.length() > 64) throw ACC_PASSWORD_MISMATCH.failure();
            var hash = jdbc.sql("SELECT password_hash FROM account WHERE account_id=?")
                    .param(user.userId())
                    .query(String.class)
                    .single();
            if (!passwords.matches(password, hash)) throw ACC_PASSWORD_MISMATCH.failure();
        } else if ("SOCIAL_REAUTH".equals(v.type()) && v.password() == null) {
            if (v.reauthProof() == null) throw ACC_REAUTH_PROOF_INVALID.failure();
            try {
                social.execute(user, v.reauthProof());
            } catch (BusinessException e) {
                if (e.getErrorCode() == ACC_SOCIAL_AUTH_INVALID || e.getErrorCode() == ACC_SOCIAL_IDENTITY_MISMATCH)
                    throw ACC_REAUTH_PROOF_INVALID.failure();
                throw e;
            }
        } else throw ACC_INVALID_REQUEST.failure();
    }
}
