package com.moduta.prediction.infra.scheduler;

import com.moduta.prediction.application.refresh.RefreshForecasts;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-PRD-05 예측 갱신을 10분 경계 2분 30초(안) 전마다 시작한다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class RefreshForecastsScheduler {

    private final RefreshForecasts refreshForecasts;

    /**
     * 한 회차는 늦어도 예측 기준 시각 6분 30초 뒤에 끝난다. 끝나지 않아도 다음 회차가 시작하기 전에 잠금을 놓아, 멈춘 회차를 다음 회차가 닫게 한다(E3).
     */
    @Scheduled(cron = "${moduta.prediction.refresh.cron:30 7/10 * * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-PRD-05", lockAtLeastFor = "1m", lockAtMostFor = "9m")
    public void run() {
        refreshForecasts.execute();
    }
}
