package com.moduta.tenant.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.moduta.tenant.application.tenant.ApplyStatusReservations;
import java.time.Duration;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/** F-TNT-19 운영 중지·종료 예정 적용. 실제 시계 대기 없이 등록된 작업과 잠금 요청을 확인한다. */
class StatusReservationSchedulerTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(ApplyStatusReservations.class, () -> mock())
            .withBean(TaskScheduler.class, () -> mock())
            .withBean(LockProvider.class, () -> mock())
            .withUserConfiguration(Scheduling.class, ReservationPollTiming.class, StatusReservationScheduler.class);

    @TestConfiguration
    @EnableScheduling
    @EnableSchedulerLock(defaultLockAtMostFor = "30m")
    static class Scheduling {}

    @ParameterizedTest
    @CsvSource({"'', 1000, 900, 500", "2500ms, 2500, 2250, 1250", "3m, 180000, 162000, 60000"})
    @DisplayName("F-TNT-19 기본 1초와 지정한 확인 간격에 맞춰 잠금 시간을 정하고 최소 유지 시간은 1분을 넘지 않는다")
    void interval(String setting, long delay, long maximum, long minimum) {
        var configured = setting.isEmpty()
                ? runner
                : runner.withPropertyValues("moduta.tenant.reservation-poll-interval=" + setting);
        configured.run(context -> {
            var tasks = context.getBean(ScheduledTaskHolder.class).getScheduledTasks();
            assertThat(tasks).hasSize(1);
            var task = (FixedDelayTask) tasks.iterator().next().getTask();
            assertThat(task.getIntervalDuration()).isEqualTo(Duration.ofMillis(delay));
            task.getRunnable().run();
            var lock = ArgumentCaptor.forClass(LockConfiguration.class);
            verify(context.getBean(LockProvider.class)).lock(lock.capture());
            assertThat(lock.getValue().getName()).isEqualTo("F-TNT-19");
            assertThat(lock.getValue().getLockAtMostFor()).isEqualTo(Duration.ofMillis(maximum));
            assertThat(lock.getValue().getLockAtLeastFor()).isEqualTo(Duration.ofMillis(minimum));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0s", "1ms", "61m"})
    @DisplayName("F-TNT-19 잠금 시간을 정할 수 없는 간격이면 시작하지 않는다")
    void invalidInterval(String setting) {
        runner.withPropertyValues("moduta.tenant.reservation-poll-interval=" + setting)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasRootCauseInstanceOf(IllegalArgumentException.class));
    }
}
