package com.moduta.rental.regional.application.fee;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.OpsAlertEventPort;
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

    /** 마지막 새 지연 뒤 이 시간 안에 생긴 지연은 같은 알림으로 본다(D-RNT-231) */
    private static final Duration SAME_ALERT = Duration.ofHours(1);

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
        boolean isFlooded = backlog.isFlooded();
        OffsetDateTime since = now.minus(SAME_ALERT);
        // 앞선 지연에 묶이면 이상 건도 남지 않는 동안 많이 밀린 것을 아무도 모른다
        boolean isAlerted = isFlooded ? fees.hasFloodDelaySince(since, DELAYED_AFTER) : fees.hasDelaySince(since);
        int marked = fees.markDelayed(now.minus(isFlooded ? PENDING_AFTER : DELAYED_AFTER), now);
        if (marked > 0 && !isAlerted) {
            alerts.requestFeeApplyDelay(
                    backlog.pendingCount(), Objects.requireNonNull(backlog.oldestConfirmedAt()), now);
        }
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
