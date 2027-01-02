package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.application.signup.RecheckRestoredMigrations;
import com.moduta.account.application.withdrawal.ApplyWithdrawal.Result;
import com.moduta.account.application.withdrawal.WithdrawalAttempts.Attempt;
import com.moduta.account.application.withdrawal.WithdrawalLocks.Verdict;
import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.*;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-09 시민 회원 탈퇴 S3, F-ACC-26 시민 탈퇴 결과 재확인. 외부 호출 사이에 이전 판정과 다음 호출 대상을 함께 커밋한다. */
@Component
@RequiredArgsConstructor
@Slf4j
class WithdrawalCheck {
    private final TransactionTemplate tx;
    private final WithdrawalAttempts attempts;
    private final WithdrawalLocks locks;
    private final SessionStore sessions;
    private final SessionTermination termination;
    private final WithdrawCitizen citizen;
    private final RecheckRestoredMigrations restored;
    private final DatabaseTime time;

    Result first(Result accepted) {
        var task = new FutureTask<>(
                () -> run(accepted.withdrawalRequestId(), time.now().plusSeconds(8)));
        Thread.startVirtualThread(task);
        try {
            return Objects.requireNonNullElse(task.get(8, TimeUnit.SECONDS), accepted);
        } catch (TimeoutException timeout) {
            task.cancel(true);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException failed) {
            log.warn(
                    "탈퇴 접수 후 판정 실패. 같은 요청으로 다시 확인합니다. ({})",
                    Objects.requireNonNullElse(failed.getCause(), failed)
                            .getClass()
                            .getSimpleName());
        }
        return accepted;
    }

    void retry(String id) {
        try {
            run(id, null);
        } catch (RuntimeException failure) {
            log.warn("탈퇴 재확인 중단. 기한 후 미완료 시도를 회수합니다. ({})", failure.getClass().getSimpleName());
        }
    }

    private @Nullable Result run(String id, @Nullable Instant firstDeadline) {
        var rental = Objects.requireNonNull(tx.execute(s -> Optional.ofNullable(attempts.claim(id, firstDeadline))))
                .orElse(null);
        if (rental == null) return null;
        var assessment = assess(rental, null);
        return assessment == null ? null : complete(assessment.attempt(), assessment.verdict());
    }

    record Assessment(Attempt attempt, Verdict verdict) {}

    @Nullable
    Assessment assess(Attempt rental, @Nullable Attempt reservedBilling) {
        var verdict = call(rental);
        if (!"APPROVED".equals(verdict.result())) return new Assessment(rental, verdict);
        var billing = Objects.requireNonNull(tx.execute(s -> {
                    if (!attempts.pending(rental)) return Optional.<Attempt>empty();
                    var now = time.now();
                    if (!attempts.finish(rental, verdict, now)) return Optional.<Attempt>empty();
                    if (reservedBilling == null) return Optional.of(attempts.billing(rental, now));
                    attempts.markBillingCalled(reservedBilling, now);
                    return Optional.of(reservedBilling);
                }))
                .orElse(null);
        return billing == null ? null : new Assessment(billing, call(billing));
    }

    private Verdict call(Attempt a) {
        var start = time.now();
        if (!start.isBefore(a.deadline())) return WithdrawalLocks.UNKNOWN;
        var verdict = locks.call(a.service(), a.owner(), a.id(), a.accepted());
        return a.manual() && !time.now().isBefore(start.plusSeconds(3)) ? WithdrawalLocks.UNKNOWN : verdict;
    }

    private @Nullable Result complete(Attempt a, Verdict v) {
        if ("UNKNOWN".equals(v.result())) {
            tx.executeWithoutResult(s -> {
                if (!attempts.pending(a)) return;
                var now = time.now();
                if (attempts.finish(a, v, now)) attempts.defer(a, now, now);
            });
            return null;
        }

        for (int retry = 0; retry < 3; retry++) {
            var before = sessions.find(a.owner(), false).orElseThrow();
            if (!"WITHDRAWING".equals(before.status()) || !time.now().isBefore(a.deadline())) return null;
            if (before.sessionId() != null && !termination.prepare(before)) continue;
            var result = Objects.requireNonNull(tx.execute(s -> {
                        var state = sessions.find(a.owner(), true).orElseThrow();
                        if (state.recordNo() != before.recordNo()
                                || !"WITHDRAWING".equals(state.status())
                                || !attempts.pending(a)) return Optional.<Result>empty();
                        var now = time.now();
                        if (!attempts.finish(a, v, now)) return Optional.<Result>empty();
                        return Optional.of(decide(state, a, v, now));
                    }))
                    .orElse(null);
            if (result != null) {
                if ("RESTORED".equals(result.status())) restored.execute(a.owner());
                return result;
            }
        }
        return null;
    }

    Result decide(SessionState state, Attempt a, Verdict v, Instant now) {
        var decision = attempts.decide(a, v, now);
        citizen.finish(state, a.id(), now, "CONFIRMED".equals(decision.status()), a.round() > 0);
        return decision;
    }
}
