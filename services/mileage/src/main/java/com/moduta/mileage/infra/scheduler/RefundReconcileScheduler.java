package com.moduta.mileage.infra.scheduler;

import com.moduta.mileage.application.payment.ReconcileDailyRefunds;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-MIL-11 환불 복구 대조 스케줄러(매일 03:00 KST 일일 실행 + 5분 주기 무응답 재시도). */
@Component
@RequiredArgsConstructor
public class RefundReconcileScheduler {

    private static final Logger log = LoggerFactory.getLogger(RefundReconcileScheduler.class);

    private final ReconcileDailyRefunds reconcileDailyRefunds;

    @Scheduled(cron = "0 0 3 * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-MIL-11:refund-reconcile", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void runDailyRefundReconcile() {
        int done = reconcileDailyRefunds.execute();
        log.info("F-MIL-11 환불 복구 일일 대조 완료: doneCount={}", done);
    }

    @Scheduled(fixedDelay = 300_000L)
    @SchedulerLock(name = "F-MIL-11:refund-reconcile-retry", lockAtMostFor = "10m", lockAtLeastFor = "10s")
    public void retryPendingRefundReconciles() {
        int done = reconcileDailyRefunds.retryPending();
        if (done > 0) {
            log.info("F-MIL-11 환불 복구 대조 무응답 재시도 완료: doneCount={}", done);
        }
    }
}
