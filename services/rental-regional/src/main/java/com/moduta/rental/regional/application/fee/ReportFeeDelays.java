package com.moduta.rental.regional.application.fee;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.OpsAlertEventPort;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.rental.DelayedFee;
import com.moduta.rental.regional.domain.rental.FeeBacklog;
import com.moduta.rental.regional.domain.rental.UnsettledFeeRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-22 요금 처리 결과 반영(E3 반영 지연). 오래 반영되지 않은 요금을 대여마다 이상 건으로, ROOT에는 한 건으로 묶어 알린다.
 *
 * <p>대여마다 트랜잭션을 나눠 한 건이 실패해도 나머지는 처리한다.
 */
@Service
@RequiredArgsConstructor
public class ReportFeeDelays {

    /** 다시 보내기를 시작하는 때. 이만큼 지난 대여가 많으면 밀린 것으로 본다 */
    private static final Duration PENDING_AFTER = Duration.ofMinutes(10);

    private static final Duration DELAYED_AFTER = Duration.ofMinutes(30);

    /** 한 번 알린 뒤 이 시간 동안 생긴 지연은 모아 다음에 알린다(D-RNT-231) */
    private static final Duration ALERT_INTERVAL = Duration.ofHours(1);

    private final UnsettledFeeRepository fees;
    private final AnomalyRepository anomalies;
    private final OpsAlertEventPort alerts;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        FeeBacklog backlog = fees.countBacklog(now.minus(PENDING_AFTER));
        StepFailures failures = new StepFailures();
        failures.run("요금 반영 지연 알림", () -> transaction.executeWithoutResult(status -> alert(backlog, now)));
        failures.run(
                "반영이 끝난 요금 반영 지연 닫기",
                () -> transaction.executeWithoutResult(status -> anomalies.closeSettledFeeDelays(now)));
        if (!backlog.isFlooded()) {
            for (DelayedFee delayed : fees.findUnreportedDelays(now.minus(DELAYED_AFTER))) {
                failures.run(
                        "요금 반영 지연 " + delayed.rentalId(),
                        () -> transaction.executeWithoutResult(status -> report(delayed, now)));
            }
        }
        failures.throwIfAny();
    }

    private void alert(FeeBacklog backlog, OffsetDateTime now) {
        fees.lockDelayCheck();
        if (isAlertedRecently(backlog, now)) {
            return;
        }
        int alerted = fees.markAlerted(now.minus(backlog.isFlooded() ? PENDING_AFTER : DELAYED_AFTER), now);
        if (alerted > 0) {
            alerts.requestFeeApplyDelay(
                    backlog.pendingCount(), Objects.requireNonNull(backlog.oldestConfirmedAt()), now);
        }
    }

    /** 많이 밀리면 이상 건도 남기지 않으므로, 마지막으로 알린 뒤에 밀리기 시작했으면 기다리지 않는다. */
    private boolean isAlertedRecently(FeeBacklog backlog, OffsetDateTime now) {
        return fees.findLastAlertedAt()
                .filter(alertedAt -> alertedAt.isAfter(now.minus(ALERT_INTERVAL)))
                .filter(alertedAt -> !backlog.isFlooded()
                        || fees.countAlertedBacklog(alertedAt).isFlooded())
                .isPresent();
    }

    private void report(DelayedFee delayed, OffsetDateTime now) {
        if (fees.lockIfUnsettled(delayed.rentalId(), delayed.revision())) {
            anomalies.insertIfAbsent(Anomaly.perRevision(
                    AnomalyType.FEE_DELAY,
                    delayed.bikeNo(),
                    delayed.rentalId(),
                    delayed.revision(),
                    Map.of("feeRevision", delayed.revision(), "confirmedAt", delayed.confirmedAt()),
                    now));
        }
    }
}
