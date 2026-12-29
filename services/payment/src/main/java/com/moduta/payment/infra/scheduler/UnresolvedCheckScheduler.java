package com.moduta.payment.infra.scheduler;

import com.moduta.payment.application.payment.CheckApprovals;
import com.moduta.payment.application.payment.ExpirePayments;
import com.moduta.payment.application.refund.CheckCardCancels;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-PAY-07 미결 결제·환불 확인. 1분마다 셋을 따로 돌려, 거래 조회가 밀려도 만료가 늦어지지 않는다(D-PAY-13). */
@Component
@RequiredArgsConstructor
public class UnresolvedCheckScheduler {

    private static final String EVERY_MINUTE = "0 * * * * *";
    private static final String ZONE = "Asia/Seoul";

    private final ExpirePayments expirePayments;
    private final CheckApprovals checkApprovals;
    private final CheckCardCancels checkCardCancels;

    @Scheduled(cron = EVERY_MINUTE, zone = ZONE)
    @SchedulerLock(name = "F-PAY-07:expire", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void expirePayments() {
        expirePayments.execute();
    }

    @Scheduled(cron = EVERY_MINUTE, zone = ZONE)
    @SchedulerLock(name = "F-PAY-07:approval", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void checkApprovals() {
        checkApprovals.execute();
    }

    @Scheduled(cron = EVERY_MINUTE, zone = ZONE)
    @SchedulerLock(name = "F-PAY-07:cancel", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void checkCardCancels() {
        checkCardCancels.execute();
    }
}
