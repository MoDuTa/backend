package com.moduta.tenant.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.moduta.tenant.application.tenant.ApplyStatusReservations;
import com.moduta.tenant.application.tenant.RefreshTenantStatus;
import com.moduta.tenant.application.tenant.RequestTeardownResult;
import com.moduta.tenant.application.tenant.RetryStatusDelivery;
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
import org.springframework.boot.convert.DurationStyle;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/** F-TNT-13·19·20 지자체 상태 갱신·예약 적용·사본 저장 확인. 등록된 작업과 잠금 요청을 확인한다. */
class StatusReservationSchedulerTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(ApplyStatusReservations.class, () -> mock())
            .withBean(TaskScheduler.class, () -> mock())
            .withBean(LockProvider.class, () -> mock())
            .withUserConfiguration(Scheduling.class, TenantScheduleConfiguration.class);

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
        verifyTiming(
                configured.withUserConfiguration(StatusReservationScheduler.class),
                "F-TNT-19",
                Duration.ofMillis(delay),
                Duration.ofMillis(maximum),
                Duration.ofMillis(minimum));
    }

    @ParameterizedTest
    @CsvSource({
        "'', PT1M, PT54S, PT30S, PT5S, PT4.5S, PT2.5S",
        "2500, PT2.5S, PT2.25S, PT1.25S, PT2.5S, PT2.25S, PT1.25S",
        "1m30s, PT90S, PT81S, PT45S, PT90S, PT81S, PT45S",
        "2m, PT2M, PT108S, PT1M, PT2M, PT108S, PT1M",
        "179999ms, PT179.999S, PT161.9991S, PT1M, PT179.999S, PT161.9991S, PT1M",
        "PT3M, PT3M, PT162S, PT1M, PT3M, PT162S, PT1M",
        "180001ms, PT180.001S, PT162.0009S, PT1M, PT180.001S, PT162.0009S, PT1M",
        "2ms, PT0.002S, PT0.0018S, PT0.001S, PT0.002S, PT0.0018S, PT0.001S",
        "1h, PT1H, PT54M, PT1M, PT1H, PT54M, PT1M",
        "1ms, PT0.001S, PT54S, PT30S, PT0.001S, PT4.5S, PT2.5S",
        "61m, PT61M, PT54S, PT30S, PT61M, PT4.5S, PT2.5S"
    })
    @DisplayName("F-TNT-13·20 전체 갱신과 저장 확인은 각각의 기본 주기와 기존 설정 형식을 유지하고 잠금 시간을 함께 바꾼다")
    void statusIntervals(
            String setting,
            Duration refresh,
            Duration refreshMax,
            Duration refreshMin,
            Duration delivery,
            Duration deliveryMax,
            Duration deliveryMin) {
        var base = runner.withInitializer(new ConfigDataApplicationContextInitializer());
        var refreshRunner = base.withBean(RefreshTenantStatus.class, () -> mock())
                .withBean("applicationTaskExecutor", TaskExecutor.class, () -> mock())
                .withUserConfiguration(TenantStatusScheduler.class);
        var deliveryRunner = base.withBean(RetryStatusDelivery.class, () -> mock())
                .withBean(RequestTeardownResult.class, () -> mock())
                .withUserConfiguration(StatusDeliveryScheduler.class);
        org.junit.jupiter.api.Assertions.assertAll(
                () -> verifyTiming(
                        setting.isEmpty()
                                ? refreshRunner
                                : refreshRunner.withPropertyValues("moduta.tenant.status-refresh-interval=" + setting),
                        "F-TNT-13",
                        refresh,
                        refreshMax,
                        refreshMin),
                () -> verifyTiming(
                        setting.isEmpty()
                                ? deliveryRunner
                                : deliveryRunner.withPropertyValues("moduta.tenant.delivery-poll-interval=" + setting),
                        "F-TNT-20",
                        delivery,
                        deliveryMax,
                        deliveryMin));
    }

    private void verifyTiming(
            ApplicationContextRunner configured, String name, Duration delay, Duration maximum, Duration minimum) {
        configured.run(context -> {
            var tasks = context.getBean(ScheduledTaskHolder.class).getScheduledTasks();
            assertThat(tasks).hasSize(1);
            var task = (FixedDelayTask) tasks.iterator().next().getTask();
            assertThat(task.getIntervalDuration()).isEqualTo(delay);
            task.getRunnable().run();
            var lock = ArgumentCaptor.forClass(LockConfiguration.class);
            verify(context.getBean(LockProvider.class)).lock(lock.capture());
            assertThat(lock.getValue().getName()).isEqualTo(name);
            assertThat(lock.getValue().getLockAtMostFor()).isEqualTo(maximum);
            assertThat(lock.getValue().getLockAtLeastFor()).isEqualTo(minimum);
            assertThat(lock.getValue().getLockAtLeastFor().toMillis())
                    .isBetween(1L, lock.getValue().getLockAtMostFor().toMillis());
        });
    }

    @ParameterizedTest
    @CsvSource({
        "179999ms, 0, 1",
        "179999ms, 2, -1",
        "180s, 0, 0",
        "180001ms, 0, -1",
        "10m, 0, -420000",
        "1h, 0, -3420000",
        "61m, 0, -3480000"
    })
    @DisplayName("F-TNT-13 전체 갱신 주기와 처리 시간에 따른 만료 여유를 계산하고 F-TNT-20 기본 점검 주기는 유지한다")
    void refreshMargin(String interval, long processingMillis, long marginMillis) {
        runner.withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("moduta.tenant.status-refresh-interval=" + interval)
                .run(context -> {
                    var refresh = context.getBean("statusRefreshTiming", TenantScheduleConfiguration.Timing.class);
                    var delivery = context.getBean("deliveryPollTiming", TenantScheduleConfiguration.Timing.class);
                    var ttl = DurationStyle.detectAndParse(
                            context.getEnvironment().getRequiredProperty("moduta.tenant.status-ttl"));
                    assertThat(ttl).isEqualTo(Duration.ofSeconds(180));
                    assertThat(delivery.interval()).isEqualTo(Duration.ofSeconds(5));
                    // 다른 쓰기가 없을 때 이전 저장부터 회차 종료까지와 다음 회차에서 저장하기까지 걸린 시간을 합친다.
                    var elapsed = refresh.interval().plusMillis(processingMillis);
                    assertThat(ttl.minus(elapsed)).isEqualTo(Duration.ofMillis(marginMillis));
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
