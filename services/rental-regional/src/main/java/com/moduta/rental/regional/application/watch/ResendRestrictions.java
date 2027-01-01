package com.moduta.rental.regional.application.watch;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.BikeRestrictionEventPort;
import com.moduta.rental.regional.application.port.OpsAlertEventPort;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.bike.PendingRestriction;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-20 단말 상태 감시(반영되지 않은 요청). bike가 반영하지 않은 사용 제한 지정과 해제를 같은 순번으로 다시 보내고, 오래 반영되지 않으면 ROOT에 한 번 알린다.
 *
 * <p>다시 보낼 시각을 조건에 넣어 옮긴 pod만 보낸다. 한 건마다 트랜잭션을 나눠 한 건이 실패해도 나머지는 보낸다.
 */
@Service
@RequiredArgsConstructor
public class ResendRestrictions {

    /** 다시 보내는 간격과 운영 경보를 요청하는 때(기능명세서 0.5, D-RNT-118) */
    private static final Duration RESEND_INTERVAL = Duration.ofMinutes(10);

    private static final Duration ALERT_AFTER = Duration.ofHours(1);

    /** 한 회차(1분)에 보내는 수 */
    private static final int LIMIT = 500;

    private final UsageRestrictionRepository restrictions;
    private final BikeRestrictionEventPort events;
    private final OpsAlertEventPort alerts;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        StepFailures failures = new StepFailures();
        for (PendingRestriction due : restrictions.findUnapplied(now, now.minus(ALERT_AFTER), LIMIT)) {
            failures.run(
                    "사용 제한 요청 다시 보내기 " + due.bikeNo() + " " + due.reasonType(),
                    () -> transaction.executeWithoutResult(status -> resend(due, now)));
        }
        failures.throwIfAny();
    }

    private void resend(PendingRestriction due, OffsetDateTime now) {
        if (restrictions.moveResendIfUnchanged(due, now.plus(RESEND_INTERVAL), now) == 0) {
            return;
        }
        events.requestAgain(due, now);
        if (due.isAlertDue()) {
            alerts.requestBikeApplyDelay(due, now);
        }
    }
}
