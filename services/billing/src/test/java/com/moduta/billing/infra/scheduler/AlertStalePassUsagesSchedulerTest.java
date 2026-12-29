package com.moduta.billing.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

import com.moduta.billing.application.pass.AlertStalePassUsages;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/** 통합 시험은 주기 작업을 끄고 돌므로 등록되는 시각은 여기서 본다. */
class AlertStalePassUsagesSchedulerTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(AlertStalePassUsages.class, () -> mock())
            .withUserConfiguration(Scheduling.class, AlertStalePassUsagesScheduler.class);

    @Test
    @DisplayName("F-BIL-15 2단계 오래 남은 사용 표시는 한국 시각 오전 9시(안)에 찾고, 시각은 설정으로 바꾼다")
    void runsDaily() {
        assertRunsAt(runner, LocalTime.of(9, 0));
        assertRunsAt(runner.withPropertyValues("moduta.billing.stale-usage-cron=0 30 7 * * *"), LocalTime.of(7, 30));
    }

    /** 다음 실행 시각은 남은 시간으로 계산돼 조금 어긋난다. */
    private static void assertRunsAt(ApplicationContextRunner runner, LocalTime expected) {
        runner.run(context -> assertThat(
                        context.getBean(ScheduledTaskHolder.class).getScheduledTasks())
                .singleElement()
                .satisfies(task -> assertThat(Objects.requireNonNull(task.nextExecution())
                                .atZone(ZoneId.of("Asia/Seoul"))
                                .toLocalTime())
                        .isCloseTo(expected, within(1, ChronoUnit.MINUTES))));
    }

    @Configuration
    @EnableScheduling
    static class Scheduling {}
}
