package com.moduta.notification.application.push;

import static com.moduta.notification.application.port.PushProvider.Outcome.*;
import static java.util.Objects.requireNonNull;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.port.PushProvider;
import com.moduta.notification.application.port.PushProvider.AuthFailure;
import com.moduta.notification.application.port.PushProvider.Result;
import com.moduta.notification.application.push.PushStore.Attempt;
import com.moduta.notification.domain.PushTokenProtection;
import java.time.*;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.*;

/** F-NTF-03 알림 저장 및 전송. UNKNOWN 커밋 뒤 호출하고, 결과 저장만 재시도한다. */
@Component
@ConditionalOnProperty(name = "moduta.notification.push.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class DispatchPush {
    private final PushStore store;
    private final TransactionTemplate transaction;
    private final PushProvider provider;
    private final PushTokenProtection protection;
    private final DatabaseTime time;
    private final AtomicBoolean authFailureReported = new AtomicBoolean();

    public void execute() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Push inside transaction");
        protection.checkKeys();
        for (var candidate : store.due()) {
            if (Thread.currentThread().isInterrupted()) return;
            var sender = provider.prepare();
            Attempt attempt = requireNonNull(transaction.execute(tx -> Optional.ofNullable(store.claim(candidate))))
                    .orElse(null);
            if (attempt == null) continue;
            var target = store.target(candidate);
            if (target.reason != null) {
                save(attempt, new Result(UNKNOWN), target.reason);
                continue;
            }
            String token;
            try {
                token = protection.reveal(
                        requireNonNull(target.device), requireNonNull(target.key), requireNonNull(target.cipher));
            } catch (RuntimeException invalid) {
                save(attempt, new Result(UNKNOWN), "TOKEN_UNREADABLE");
                continue;
            }
            Result result;
            try {
                result = sender.send(
                        token,
                        requireNonNull(target.notificationId),
                        requireNonNull(target.deadline).toInstant());
            } catch (RuntimeException failure) {
                result = new Result(UNKNOWN);
            }
            // 제공사 접수가 확인될 때까지 회차마다 같은 경고를 남기지 않는다.
            if (result.outcome() == ACCEPTED) authFailureReported.set(false);
            if (result.authFailure() == AuthFailure.COMMON && authFailureReported.compareAndSet(false, true))
                log.warn("PROVIDER_AUTH_FAILED");
            save(attempt, result, null);
            if (result.authFailure() == AuthFailure.COMMON || result.authFailure() == AuthFailure.UNCLASSIFIED) return;
        }
    }

    private void save(Attempt attempt, Result result, @Nullable String skipped) {
        try {
            transaction.executeWithoutResult(tx -> recordResult(attempt, result, skipped));
        } catch (DataAccessException | TransactionException failure) {
            transaction.executeWithoutResult(tx -> recordResult(attempt, result, skipped));
        }
    }

    private void recordResult(Attempt attempt, Result result, @Nullable String skipped) {
        if (!store.lockResult(attempt)) return;
        if (skipped != null) {
            store.finish(attempt, "SKIPPED", skipped, null);
            return;
        }
        switch (result.outcome()) {
            case EXPIRED -> {
                // 선점 후 호출 직전에 기한이 지난 경우에도 세션 만료와 업무 기한을 구분한다.
                var reason = store.target(attempt.candidate()).reason;
                store.finish(attempt, "SKIPPED", reason == null ? "EXPIRED" : reason, null);
            }
            case ACCEPTED -> store.finish(attempt, "ACCEPTED", null, null);
            case UNKNOWN -> store.finish(attempt, "UNKNOWN", "PROVIDER_UNKNOWN", null);
            case TOKEN_INVALID -> {
                store.unlink(attempt.candidate());
                store.finish(attempt, "PERM_FAILED", "TOKEN_INVALID", null);
            }
            case REJECTED -> {
                String reason = switch (result.authFailure()) {
                    case COMMON -> "PROVIDER_AUTH_FAILED";
                    case THIRD_PARTY -> "THIRD_PARTY_AUTH_ERROR";
                    default -> "PROVIDER_REJECTED";
                };
                store.finish(attempt, "PERM_FAILED", reason, null);
            }
            case QUOTA_EXCEEDED, UNAVAILABLE -> retry(attempt, result);
        }
    }

    private void retry(Attempt attempt, Result result) {
        var current = store.target(attempt.candidate());
        if (current.reason != null) {
            store.finish(attempt, "SKIPPED", current.reason, null);
            return;
        }
        OffsetDateTime next = null;
        if (attempt.number() < 3) {
            Duration wait = Duration.ofSeconds(
                    60L * attempt.number() + ThreadLocalRandom.current().nextInt(11));
            if (result.retryAfter().compareTo(wait) > 0) wait = result.retryAfter();
            var now = time.now().atOffset(ZoneOffset.UTC);
            var deadline = requireNonNull(current.deadline);
            if (wait.compareTo(Duration.between(now, deadline)) < 0) next = now.plus(wait);
        }
        store.finish(attempt, "TEMP_FAILED", result.outcome().name(), next);
    }
}
