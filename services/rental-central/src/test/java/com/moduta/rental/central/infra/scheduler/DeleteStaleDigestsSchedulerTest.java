package com.moduta.rental.central.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

import com.moduta.rental.central.application.history.DeleteStaleDigests;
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
class DeleteStaleDigestsSchedulerTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(DeleteStaleDigests.class, () -> mock())
            .withUserConfiguration(Scheduling.class, DeleteStaleDigestsScheduler.class);

    @Test
    @DisplayName("F-RNT-34 철거 전 3단계 남은 묶음은 한국 시각 04:40(안)에 지우고, 시각은 설정으로 바꾼다")
    void runsDaily() {
        assertRunsAt(runner, LocalTime.of(4, 40));
        assertRunsAt(
                runner.withPropertyValues("moduta.rental.handover-cleanup-cron=0 40 12 * * *"), LocalTime.of(12, 40));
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
