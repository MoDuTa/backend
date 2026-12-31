package com.moduta.billing.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.moduta.billing.application.payment.CheckPayments;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/** 통합 시험은 주기 작업을 끄고 돌므로 등록되는 주기는 여기서 본다. */
class CheckPaymentsSchedulerTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(CheckPayments.class, () -> mock())
            .withUserConfiguration(Scheduling.class, CheckPaymentsScheduler.class);

    @Test
    @DisplayName("F-BIL-21 1분마다 미결 결제를 확인하고, 주기 작업을 끄면 등록하지 않는다")
    void runsEveryMinute() {
        runner.run(context -> {
            assertThat(context.getBean(ScheduledTaskHolder.class).getScheduledTasks())
                    .singleElement()
                    .satisfies(task -> assertThat(
                                    Duration.between(Instant.now(), Objects.requireNonNull(task.nextExecution())))
                            .isLessThanOrEqualTo(Duration.ofMinutes(1)));
            context.getBean(CheckPaymentsScheduler.class).run();
            verify(context.getBean(CheckPayments.class)).execute();
        });
        runner.withPropertyValues("moduta.scheduler.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(CheckPaymentsScheduler.class));
    }

    @Configuration
    @EnableScheduling
    static class Scheduling {}
}
