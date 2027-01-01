package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.payment.CheckPayments;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-21 미결 결제·환불 상태 확인(1단계 미결 결제). 1분마다 확인할 구매 주문과 미납 결제 요청을 찾는다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class CheckPaymentsScheduler {

    private final CheckPayments checkPayments;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-21:payment", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        checkPayments.execute();
    }
}
