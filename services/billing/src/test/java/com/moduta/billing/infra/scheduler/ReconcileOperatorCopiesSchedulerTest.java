package com.moduta.billing.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.moduta.billing.application.opscase.ReconcileOperatorCopies;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.assertj.core.data.TemporalUnitOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/** 통합 시험은 주기 작업을 끄고 돌므로 등록되는 시각은 여기서 본다. */
class ReconcileOperatorCopiesSchedulerTest {

    /** 다음 시각은 남은 시간으로 되짚은 값이라 1초보다 작은 차이가 난다. */
    private static final TemporalUnitOffset NEAR = within(1, ChronoUnit.SECONDS);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(ReconcileOperatorCopies.class, () -> mock())
            .withUserConfiguration(Scheduling.class, ReconcileOperatorCopiesScheduler.class);

    @Test
    @DisplayName("F-BIL-21 매일 새벽 4시에 담당 계정을 대조하고, 시각은 설정으로 바꾸며, 주기 작업을 끄면 등록하지 않는다")
    void runsDaily() {
        runner.run(context -> {
            assertThat(nextTime(context.getBean(ScheduledTaskHolder.class))).isCloseTo(LocalTime.of(4, 0), NEAR);
            context.getBean(ReconcileOperatorCopiesScheduler.class).run();
            verify(context.getBean(ReconcileOperatorCopies.class)).execute();
        });
        runner.withPropertyValues("moduta.billing.operator-copy-cron=0 0 12 * * *")
                .run(context -> assertThat(nextTime(context.getBean(ScheduledTaskHolder.class)))
                        .isCloseTo(LocalTime.NOON, NEAR));
        runner.withPropertyValues("moduta.scheduler.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ReconcileOperatorCopiesScheduler.class));
    }

    private static LocalTime nextTime(ScheduledTaskHolder tasks) {
        assertThat(tasks.getScheduledTasks()).hasSize(1);
        return Objects.requireNonNull(
                        tasks.getScheduledTasks().iterator().next().nextExecution())
                .atZone(ZoneId.of("Asia/Seoul"))
                .toLocalTime();
    }

    @Configuration
    @EnableScheduling
    static class Scheduling {}
}
