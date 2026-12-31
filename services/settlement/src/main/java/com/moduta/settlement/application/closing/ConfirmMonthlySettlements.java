package com.moduta.settlement.application.closing;

import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.settlement.application.port.PaymentPort;
import com.moduta.settlement.application.port.PaymentUnansweredException;
import com.moduta.settlement.domain.monthly.HoldReason;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import com.moduta.settlement.domain.monthly.MonthlyTenantListRepository;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * F-SET-03 월 정산 확정. 끝난 달 가운데 지자체 목록을 모두 저장하지 못했거나 확정하지 못한 달을 지자체마다 payment와 비교해 맞는 달만 확정한다.
 *
 * <p>한 지자체가 실패해도 나머지는 계속한다. payment가 답하지 않은 지자체는 나머지를 끝낸 뒤 이 안에서 기다렸다가 다시 부른다(D-SET-11).
 */
@Slf4j
@Service
public class ConfirmMonthlySettlements {

    /** 한 번에 비교하는 지자체 수와 다시 부르는 횟수(기능명세서 0.5의 안) */
    private static final int PARALLEL_TENANTS = 10;

    private static final int MAX_RETRIES = 3;
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final PaymentPort payment;
    private final MonthCloser closer;
    private final OverdueAlerter alerter;
    private final MonthlySettlementRepository months;
    private final MonthlyTenantListRepository tenantLists;
    private final DatabaseTime databaseTime;
    private final Duration retryInterval;

    public ConfirmMonthlySettlements(
            PaymentPort payment,
            MonthCloser closer,
            OverdueAlerter alerter,
            MonthlySettlementRepository months,
            MonthlyTenantListRepository tenantLists,
            DatabaseTime databaseTime,
            @Value("${moduta.settlement.retry-interval:5m}") Duration retryInterval) {
        this.payment = payment;
        this.closer = closer;
        this.alerter = alerter;
        this.months = months;
        this.tenantLists = tenantLists;
        this.databaseTime = databaseTime;
        this.retryInterval = retryInterval;
    }

    public void execute() {
        LocalDate today = LocalDate.ofInstant(databaseTime.now(), KOREA);
        List<MonthWork> remaining = findWork(today);
        for (int retried = 0; ; retried++) {
            remaining = compareAll(remaining, today);
            if (remaining.isEmpty() || retried == MAX_RETRIES) {
                break;
            }
            log.warn("payment의 답을 받지 못한 정산월이 {}개 있어 {}분 뒤 다시 부릅니다", remaining.size(), retryInterval.toMinutes());
            if (!waitBeforeRetry()) {
                return;
            }
        }
        remaining.forEach(work -> holdUnanswered(work, today));
        alerter.alert(today);
    }

    /**
     * 끝내지 못한 정산월 하나
     *
     * @param targets 답을 받지 못한 지자체. 지자체 목록부터 받아야 하면 null
     */
    private record MonthWork(LocalDate month, @Nullable List<ClosingTarget> targets) {}

    /** 저장하지 못한 지자체는 payment의 목록에서만 찾을 수 있다. 확인할 달을 먼저 남겨, 모두 만들지 못한 달은 달이 바뀌어도 본다(D-SET-05). */
    private List<MonthWork> findWork(LocalDate today) {
        LocalDate lastMonth = today.withDayOfMonth(1).minusMonths(1);
        try {
            tenantLists.addMonthsUntil(lastMonth);
        } catch (RuntimeException e) {
            log.error("확인할 정산월을 남기지 못했습니다. 이미 남긴 달만 확인하고 다음 날 다시 남깁니다", e);
        }
        TreeSet<LocalDate> targetMonths = new TreeSet<>(months.findUnclosedMonths(lastMonth));
        targetMonths.addAll(tenantLists.findUnsavedMonths(lastMonth));
        return targetMonths.stream().map(month -> new MonthWork(month, null)).toList();
    }

    /**
     * 이른 달부터 비교한다. 앞 달에 채운 수납을 기다리던 환불이 뒤 달에 반영된 다음 그 달을 비교하게 한다(D-SET-10).
     *
     * @return 답을 받지 못해 남은 것
     */
    private List<MonthWork> compareAll(List<MonthWork> works, LocalDate today) {
        List<MonthWork> unanswered = new ArrayList<>();
        for (MonthWork work : works) {
            try {
                List<ClosingTarget> targets =
                        work.targets() == null ? findTargets(work.month(), today) : work.targets();
                List<ClosingTarget> left = compareTenants(targets);
                if (!left.isEmpty()) {
                    unanswered.add(new MonthWork(work.month(), left));
                }
            } catch (PaymentUnansweredException e) {
                log.warn("정산월 {}의 지자체 목록을 받지 못했습니다", work.month(), e);
                unanswered.add(work);
            } catch (RuntimeException e) {
                log.error("정산월 {}을 비교하지 못했습니다. 다음 날 다시 비교합니다", work.month(), e);
            }
        }
        return unanswered;
    }

    /** 1단계. 이미 확정한 지자체는 뺀다. */
    private List<ClosingTarget> findTargets(LocalDate month, LocalDate today) {
        if (!tenantLists.isSaved(month)) {
            saveTenants(month);
        }
        return toTargets(month, today);
    }

    /** payment에만 거래가 있는 지자체는 집계 중인 월 정산을 만든다. 모두 만들었을 때만 그 달의 목록을 다시 보지 않는다. */
    private void saveTenants(LocalDate month) {
        boolean isAllSaved = true;
        for (String tenantId : payment.listTenants(month)) {
            try {
                months.createIfAbsent(tenantId, month);
            } catch (RuntimeException e) {
                isAllSaved = false;
                log.error("월 정산을 만들지 못했습니다. 다음 날 다시 찾습니다. 지자체 {}, 정산월 {}", tenantId, month, e);
            }
        }
        if (!isAllSaved) {
            return;
        }
        try {
            tenantLists.markSaved(month, databaseTime.now().atOffset(ZoneOffset.UTC));
        } catch (RuntimeException e) {
            log.error("지자체 목록을 모두 저장했다고 남기지 못했습니다. 다음 날 목록을 다시 봅니다. 정산월 {}", month, e);
        }
    }

    private List<ClosingTarget> toTargets(LocalDate month, LocalDate today) {
        return months.findUnclosedTenants(month).stream()
                .map(tenantId -> new ClosingTarget(tenantId, month, today))
                .toList();
    }

    /** @return 답을 받지 못한 지자체 */
    private List<ClosingTarget> compareTenants(List<ClosingTarget> targets) {
        ConcurrentLinkedQueue<ClosingTarget> unanswered = new ConcurrentLinkedQueue<>();
        forEachInParallel(targets, target -> {
            try {
                closer.compare(target);
            } catch (PaymentUnansweredException e) {
                log.warn("payment의 답을 받지 못했습니다. 지자체 {}, 정산월 {}", target.getTenantId(), target.getMonth(), e);
                unanswered.add(target);
            } catch (RuntimeException e) {
                log.error(
                        "월 정산을 저장하지 못했습니다. 다음 날 다시 비교합니다. 지자체 {}, 정산월 {}", target.getTenantId(), target.getMonth(), e);
            }
        });
        return List.copyOf(unanswered);
    }

    /** 모두 끝날 때까지 기다린다. */
    private static void forEachInParallel(List<ClosingTarget> targets, Consumer<ClosingTarget> action) {
        @Nullable String requestId = LogContext.requestId();
        @Nullable String job = MDC.get(LogContext.JOB);
        try (ExecutorService workers = Executors.newFixedThreadPool(
                PARALLEL_TENANTS, Thread.ofVirtual().name("monthly-close-", 0).factory())) {
            for (ClosingTarget target : targets) {
                workers.execute(() -> {
                    try {
                        LogContext.put(LogContext.REQUEST_ID, requestId);
                        LogContext.put(LogContext.JOB, job);
                        LogContext.put(LogContext.TENANT_ID, target.getTenantId());
                        action.accept(target);
                    } finally {
                        LogContext.clear();
                    }
                });
            }
        }
    }

    /** E1. 지자체 목록을 받지 못한 달은 확정하지 못한 지자체를 모두 보류한다. */
    private void holdUnanswered(MonthWork work, LocalDate today) {
        List<ClosingTarget> unanswered = work.targets();
        if (unanswered != null) {
            unanswered.forEach(target -> holdUnanswered(target, HoldReason.NO_RESPONSE));
            return;
        }
        try {
            for (ClosingTarget target : toTargets(work.month(), today)) {
                target.addComparisons(MAX_RETRIES + 1);
                holdUnanswered(target, HoldReason.NO_TENANT_LIST);
            }
        } catch (RuntimeException e) {
            log.error("정산월 {}을 보류하지 못했습니다. 다음 날 다시 비교합니다", work.month(), e);
        }
    }

    private void holdUnanswered(ClosingTarget target, HoldReason reason) {
        try {
            closer.holdUnanswered(target, reason);
        } catch (RuntimeException e) {
            log.error("월 정산을 보류하지 못했습니다. 지자체 {}, 정산월 {}", target.getTenantId(), target.getMonth(), e);
        }
    }

    /** @return 서버가 꺼지는 중이면 false. 남은 지자체는 다음 날 다시 비교한다 */
    private boolean waitBeforeRetry() {
        try {
            Thread.sleep(retryInterval);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
