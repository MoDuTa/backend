package com.moduta.mileage.infra.scheduler;

import com.moduta.mileage.application.payment.ReconcileOpenPaymentHolds;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-MIL-08 미종결 결제 보류 자동 대사 스케줄러(1분 주기). */
@Component
@RequiredArgsConstructor
public class PaymentHoldReconcileScheduler {

    private static final Logger log = LoggerFactory.getLogger(PaymentHoldReconcileScheduler.class);

    private final ReconcileOpenPaymentHolds reconcileOpenPaymentHolds;

    @Scheduled(fixedDelay = 60_000L)
    @SchedulerLock(name = "F-MIL-08:hold-reconcile", lockAtMostFor = "5m", lockAtLeastFor = "10s")
    public void runHoldReconcile() {
        int processed = reconcileOpenPaymentHolds.execute();
        if (processed > 0) {
            log.info("F-MIL-08 미종결 결제 보류 자동 대사 완료: processed={}", processed);
        }
    }
}
