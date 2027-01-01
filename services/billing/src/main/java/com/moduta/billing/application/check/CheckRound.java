package com.moduta.billing.application.check;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.domain.CheckPlan;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-BIL-21 미결 결제·환불 상태 확인의 한 회차(4단계, E1, E2). 결과를 모르는 결제와 환불을 한 건씩 payment에 확인하는 방법이 같다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckRound {

    /** 한 회차에 한 지자체에서 볼 최대 건수(안). 구매 주문, 미납 결제 요청, 이용권 환불, 차액 환불마다 따로 센다 */
    public static final int LIMIT_PER_TENANT = 100;

    /** 이 시간이 지나면 새 건을 시작하지 않는다. 마지막 건이 응답을 3초 기다려도 잠금 54초 안에 끝난다 */
    private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

    private final AlertPort alerts;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /** 결과를 모르는 시도 하나 */
    public interface Attempt {

        OpsCaseTarget target();

        /** 대상 번호. payment의 멱등 키이기도 하다 */
        String id();

        String tenantId();

        /** 이번에도 결과를 모를 때의 다음 확인과 경보를 정한다. {@code checkedAt}은 회차가 시작된 분이다. */
        CheckPlan plan(OffsetDateTime checkedAt);

        /** 이번 회차에서 먼저 볼지. 뒤로 밀리면 ROOT 경보가 늦어지는 시도다. */
        boolean goesFirst(OffsetDateTime checkedAt);

        /** payment를 부르기 전에 이번 확인을 남긴다. 다른 쪽이 먼저 집었거나 결과가 확정됐으면 0 */
        int startIfUnchanged(CheckPlan plan);

        /** payment에 묻고 최종 결과가 왔으면 반영한다. 트랜잭션 밖에서 부른다. */
        void check();

        /** ROOT에 알린 것으로 표시한다. 이미 알렸거나, 결과가 확정됐거나, 부르는 사이 결제 번호를 받아 횟수를 새로 세면 0 */
        int markOpsAlertedIfUnchanged(CheckPlan plan, OffsetDateTime alertedAt);

        /** 알릴 때가 된 시도를 배정된 담당자에게도 알린다. 담당자가 없는 시도는 아무것도 하지 않는다. */
        default void alertOperator(OffsetDateTime alertedAt) {}
    }

    /**
     * 먼저 볼 시도부터, 그 안에서는 받은 순서대로 확인한다. 한 건이 실패해도 나머지를 계속하고, 남은 건은 다음 회차가 이어서 본다.
     *
     * <p>지자체별로 번갈아서만 보면, 한 회차에 몇 건만 확인할 때 미결이 몰린 지자체는 한 건씩만 차례가 와 경보가 크게 늦는다. 먼저 볼 시도는 한 번 확인하면 뒤로
     * 빠지므로 다른 지자체를 계속 막지 않는다.
     *
     * @param findDue 회차가 시작된 시각에 확인할 때가 된 시도를 지자체별로 번갈아 찾는 일
     */
    public void run(Function<OffsetDateTime, List<? extends Attempt>> findDue) {
        OffsetDateTime startedAt = now();
        OffsetDateTime endsAt = startedAt.plus(TIME_LIMIT);
        OffsetDateTime checkedAt = startedAt.truncatedTo(ChronoUnit.MINUTES);
        List<? extends Attempt> due = findDue.apply(startedAt).stream()
                .sorted(Comparator.comparing(attempt -> !attempt.goesFirst(checkedAt)))
                .toList();
        for (int done = 0; done < due.size(); done++) {
            if (!now().isBefore(endsAt)) {
                log.warn("시간이 다 되어 미결 {}건을 다음 회차로 넘깁니다", due.size() - done);
                return;
            }
            Attempt attempt = due.get(done);
            try {
                check(attempt, checkedAt);
            } catch (RuntimeException e) {
                log.error("미결 한 건을 확인하지 못했습니다. 나머지를 계속합니다. {} {}", attempt.target(), attempt.id(), e);
            }
        }
    }

    private void check(Attempt attempt, OffsetDateTime checkedAt) {
        LogContext.businessId(attempt.id());
        CheckPlan plan = attempt.plan(checkedAt);
        // 부르기 전에 다음 확인 시각을 저장한다. 부르다 멈추거나 예외가 나도 이 건이 앞자리를 차지해 나머지를 막지 않는다
        Integer started = transaction.execute(status -> attempt.startIfUnchanged(plan));
        if (started == null || started == 0) {
            return;
        }
        try {
            attempt.check();
        } catch (RuntimeException e) {
            // 결과를 저장하지 못하는 일이 되풀이돼도 아래에서 알릴 수 있게 여기서 멈추지 않는다
            log.error("payment가 답한 결과를 반영하지 못했습니다. {} {}", attempt.target(), attempt.id(), e);
        }
        if (plan.needsAlert()) {
            transaction.executeWithoutResult(status -> alertOverdue(attempt, plan));
            // ROOT에 이미 알렸어도 담당자는 나중에 배정될 수 있어 확인할 때마다 따로 본다
            transaction.executeWithoutResult(status -> attempt.alertOperator(now()));
        }
    }

    /** E2. 결과가 아직 확정되지 않았으면 ROOT에 한 번 알리고 확인을 계속한다. */
    private void alertOverdue(Attempt attempt, CheckPlan plan) {
        OffsetDateTime now = now();
        if (attempt.markOpsAlertedIfUnchanged(plan, now) == 0) {
            return;
        }
        log.error("payment의 결과를 {}회 확인해도 알 수 없습니다. {} {}", plan.checkCount(), attempt.target(), attempt.id());
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_CHECK_OVERDUE,
                attempt.tenantId(),
                attempt.id(),
                attempt.id(),
                now,
                Map.of("targetType", attempt.target().name(), "checkCount", plan.checkCount())));
    }

    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
