package com.moduta.settlement.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.moduta.settlement.application.closing.ConfirmMonthlySettlements;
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
class ConfirmMonthlySettlementsSchedulerTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(ConfirmMonthlySettlements.class, () -> mock())
            .withUserConfiguration(Scheduling.class, ConfirmMonthlySettlementsScheduler.class);

    @Test
    @DisplayName("F-SET-03 매일 한국 시각 02:00에 확정하고, 시각은 설정으로 바꾸며, 주기 작업을 끄면 등록하지 않는다")
    void runsDaily() {
        runner.run(context -> {
            assertRunsAt(context.getBean(ScheduledTaskHolder.class), LocalTime.of(2, 0));
            context.getBean(ConfirmMonthlySettlementsScheduler.class).run();
            verify(context.getBean(ConfirmMonthlySettlements.class)).execute();
        });
        runner.withPropertyValues("moduta.settlement.confirm-cron=0 30 10 * * *")
                .run(context -> assertRunsAt(context.getBean(ScheduledTaskHolder.class), LocalTime.of(10, 30)));
        runner.withPropertyValues("moduta.scheduler.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ConfirmMonthlySettlementsScheduler.class));
    }

    private static void assertRunsAt(ScheduledTaskHolder tasks, LocalTime time) {
        assertThat(tasks.getScheduledTasks())
                .singleElement()
                .satisfies(task -> assertThat(Objects.requireNonNull(task.nextExecution())
                                .atZone(ZoneId.of("Asia/Seoul"))
                                .toLocalTime())
                        // 남은 시간을 재서 더한 값이라 몇 밀리초가 다르다
                        .isCloseTo(time, within(1, ChronoUnit.SECONDS)));
    }

    @Configuration
    @EnableScheduling
    static class Scheduling {}
}
