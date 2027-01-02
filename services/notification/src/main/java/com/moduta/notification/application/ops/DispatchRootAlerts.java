package com.moduta.notification.application.ops;

import static java.util.Objects.requireNonNull;

import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.intake.OpsAlert;
import com.moduta.notification.application.ops.RootAlertStore.Attempt;
import com.moduta.notification.application.port.RootAlertChannel;
import com.moduta.notification.application.port.RootAlertChannel.Alert;
import com.moduta.notification.application.port.RootAlertChannel.Outcome;
import com.moduta.notification.application.port.RootAlertChannel.Result;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-03 알림 저장 및 전송. 실제 운영 매체와 전환 절차가 정해질 때까지 자동 실행하지 않는다. */
@Component
@RequiredArgsConstructor
public class DispatchRootAlerts {
    private final RootAlertStore store;
    private final TransactionTemplate transaction;
    private final DatabaseTime time;
    private final JsonMapper json;

    public void execute(RootAlertChannel channel) {
        requireNonNull(channel);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("ROOT alert inside transaction");
        for (var candidate : store.due()) {
            if (Thread.currentThread().isInterrupted()) return;
            var claimed = requireNonNull(transaction.execute(tx -> store.claim(candidate)));
            if (claimed.isEmpty()) continue;
            var attempt = claimed.get();
            Alert alert;
            try {
                alert = validated(attempt.alert());
            } catch (UnreadableEventException invalid) {
                save(() -> store.finish(attempt, "SKIPPED", "INVALID_ALERT", null));
                continue;
            }
            if (!time.now().isBefore(alert.validUntil().toInstant())) {
                save(() -> store.finish(attempt, "SKIPPED", "EXPIRED", null));
                continue;
            }
            var result = send(channel, alert);
            save(() -> recordResult(attempt, result));
        }
    }

    private Alert validated(Alert a) {
        var params = OpsAlert.rootParams(a.kind(), a.tenant(), a.businessId(), a.causeId(), json.readTree(a.params()));
        return new Alert(
                a.deliveryId(),
                a.source(),
                a.kind(),
                a.tenant(),
                a.causeId(),
                a.businessId(),
                a.priority(),
                params.toString(),
                a.validUntil());
    }

    // 커밋 여부가 불명확해도 같은 시도의 결과 저장만 다시 한다.
    private void save(Runnable write) {
        try {
            transaction.executeWithoutResult(tx -> write.run());
        } catch (DataAccessException | TransactionException failure) {
            transaction.executeWithoutResult(tx -> write.run());
        }
    }

    private void recordResult(Attempt attempt, Result result) {
        var outcome = result.outcome();
        OffsetDateTime next = null;
        if (outcome == Outcome.TEMP_FAILED) {
            var now = time.now();
            var end = attempt.alert().validUntil();
            if (!now.isBefore(end.toInstant())) {
                store.finish(attempt, "SKIPPED", "EXPIRED", null);
                return;
            }
            var retry = result.retryAt();
            if (retry != null && retry.toInstant().isAfter(now) && retry.isBefore(end)) {
                // PostgreSQL의 마이크로초 단위로 올려서 지정 시각보다 일찍 보내지 않는다.
                var rounded = retry.plusNanos(999).truncatedTo(ChronoUnit.MICROS);
                if (rounded.isBefore(end)) next = rounded;
            }
        }
        String reason = outcome == Outcome.ACCEPTED ? null : "OPS_" + outcome.name();
        store.finish(attempt, outcome.name(), reason, next);
    }

    private Result send(RootAlertChannel channel, Alert alert) {
        try {
            return requireNonNull(channel.send(alert));
        } catch (RuntimeException failure) {
            return new Result(Outcome.UNKNOWN, null);
        }
    }
}
