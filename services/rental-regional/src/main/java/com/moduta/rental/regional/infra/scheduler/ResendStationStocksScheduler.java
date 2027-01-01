package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.station.ResendStationStocks;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-30 대여소별 재고 다시 보내기. 1시간마다(안) 대여소의 수량을 다시 세어 보낸다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ResendStationStocksScheduler {

    private final ResendStationStocks resendStationStocks;

    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-30", lockAtLeastFor = "1m", lockAtMostFor = "54m")
    public void run() {
        resendStationStocks.execute();
    }
}
