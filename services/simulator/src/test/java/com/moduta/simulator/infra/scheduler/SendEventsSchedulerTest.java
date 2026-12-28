package com.moduta.simulator.infra.scheduler;

import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.AppFixture;
import com.moduta.simulator.application.device.DeviceTestConfig;
import com.moduta.simulator.application.device.ResendEvents;
import com.moduta.simulator.application.device.SendEvents;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/** 시험에서는 주기 작업을 끄므로 커밋 뒤에 보내는 연결만 따로 켠다. */
@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class SendEventsSchedulerTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class AfterCommit {

        @Bean
        SendEventsScheduler sendEventsScheduler(SendEvents sendEvents, ResendEvents resendEvents) {
            return new SendEventsScheduler(sendEvents, resendEvents);
        }
    }

    @MockitoBean
    DeviceMessagePort rental;

    @Autowired
    AppFixture app;

    @Autowired
    TransactionTemplate transaction;

    @Test
    @DisplayName("S1 2단계 D-SIM-18 사건을 남기고 커밋하면 바로 보내고, 앱에 주는 응답은 rental의 응답을 기다리지 않는다")
    void sendsAfterCommitWithoutBlockingApp() throws InterruptedException {
        app.createDevice();
        CountDownLatch isAnswered = new CountDownLatch(1);
        AtomicInteger sent = new AtomicInteger();
        doAnswer(call -> {
                    sent.incrementAndGet();
                    assertThat(isAnswered.await(10, TimeUnit.SECONDS)).isTrue();
                    return 2L;
                })
                .when(rental)
                .sendEvents(any(), any(), any(), any());

        assertThat(app.rent(RENTAL).getResult()).isEqualTo(UnlockWithPermitResult.Outcome.OK);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        isAnswered.countDown();

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(app.pendingSeqs()).isEmpty());
        assertThat(sent).hasValue(1);
    }

    @Test
    @DisplayName("S1 1단계 사건을 남긴 트랜잭션이 되돌아가면 보내지 않는다")
    void doesNotSendAfterRollback() {
        app.createDevice();
        AtomicInteger sent = new AtomicInteger();
        doAnswer(call -> {
                    sent.incrementAndGet();
                    return 2L;
                })
                .when(rental)
                .sendEvents(any(), any(), any(), any());
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);

        transaction.executeWithoutResult(status -> {
            app.sendPermit(permit);
            status.setRollbackOnly();
        });
        assertThat(app.pendingSeqs()).isEmpty();
        app.sendPermit(permit);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(app.pendingSeqs()).isEmpty());
        await().atMost(Duration.ofSeconds(10)).until(() -> sent.get() == 1);
        assertThat(sent).hasValue(1);
    }
}
