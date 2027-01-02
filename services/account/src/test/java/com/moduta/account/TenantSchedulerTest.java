package com.moduta.account;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.account.application.session.SyncSessions;
import com.moduta.account.application.staff.ReconcileAccountTenants;
import com.moduta.account.infra.scheduler.*;
import java.time.Instant;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.*;

/** F-ACC-20 세션·계정 상태 확인, F-ACC-23 지자체 상태 변경 반영의 실행 자원 분리. */
class TenantSchedulerTest {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableScheduling
    static class Timers {}

    @Test
    @DisplayName("F-ACC-20·23 기본 타이머 스레드가 하나여도 Tenant 응답 대기 중 세션 동기화를 실행한다")
    void syncWhileTenantIsWaiting() {
        var sync = mock(SyncSessions.class);
        var tenants = mock(ReconcileAccountTenants.class);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
                    started.countDown();
                    release.await(10, TimeUnit.SECONDS);
                    return null;
                })
                .when(tenants)
                .execute(false);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(Timers.class, SessionSyncScheduler.class, TenantReconciliationScheduler.class)
                .withBean(SyncSessions.class, () -> sync)
                .withBean(ReconcileAccountTenants.class, () -> tenants)
                .withPropertyValues("spring.task.scheduling.pool.size=1", "moduta.account.tenant-cron=-")
                .run(context -> {
                    var retry = TenantReconciliationScheduler.class
                            .getMethod("retry")
                            .getAnnotation(Scheduled.class);
                    var timer = context.getBean(retry.scheduler(), TaskScheduler.class);
                    var sessions = context.getBean("taskScheduler", TaskScheduler.class);
                    assertThat(timer).isNotSameAs(sessions);
                    var waiting =
                            timer.schedule(context.getBean(TenantReconciliationScheduler.class)::retry, Instant.now());
                    try {
                        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                        var task = sessions.schedule(context.getBean(SessionSyncScheduler.class)::run, Instant.now());
                        task.get(3, TimeUnit.SECONDS);
                        verify(sync).execute();
                        verify(tenants).execute(false);
                    } finally {
                        release.countDown();
                    }
                    waiting.get(3, TimeUnit.SECONDS);
                });
    }
}
