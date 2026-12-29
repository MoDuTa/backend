package com.moduta.billing.infra.scheduler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.moduta.billing.application.copy.FillMissingTenantCopy;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Timeout(10)
class FillMissingTenantCopyRunnerTest {

    private final FillMissingTenantCopy fillMissingTenantCopy = mock();
    private final FillMissingTenantCopyRunner runner = new FillMissingTenantCopyRunner(fillMissingTenantCopy);

    @AfterEach
    void stop() {
        runner.stop();
    }

    @Test
    @DisplayName("F-BIL-22 4단계 tenant가 답하지 않는 동안에도 요청한 시민을 기다리게 하지 않는다")
    void doesNotBlock() {
        CountDownLatch answered = new CountDownLatch(1);
        doAnswer(call -> {
                    answered.await();
                    return null;
                })
                .when(fillMissingTenantCopy)
                .execute(any());

        // 줄이 가득 차 버려지는 것까지 넣어도 바로 돌아온다
        for (int number = 0; number < 500; number++) {
            runner.onRequested(new FillMissingTenantCopy.Requested("001"));
        }
        verify(fillMissingTenantCopy, after(200).times(2)).execute("001");

        answered.countDown();
        verify(fillMissingTenantCopy, timeout(5_000).times(102)).execute("001");
    }

    @Test
    @DisplayName("F-BIL-22 4단계 앱에서 알린 지자체를 따로 도는 스레드가 채운다")
    void listensInApplication() {
        new ApplicationContextRunner()
                .withBean(FillMissingTenantCopy.class, () -> fillMissingTenantCopy)
                .withUserConfiguration(FillMissingTenantCopyRunner.class)
                .run(context -> {
                    context.publishEvent(new FillMissingTenantCopy.Requested("001"));
                    verify(fillMissingTenantCopy, timeout(5_000)).execute("001");
                });
    }
}
