package com.moduta.billing.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.application.arrears.RequestArrearsPayment;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 겹친 요청과 밀린 요청은 {@link RetryOrderPaymentRunnerTest}가 함께 본다. */
class RetryArrearsPaymentRunnerTest {

    private final RequestArrearsPayment requestArrearsPayment = mock();

    @Test
    @DisplayName("F-BIL-06 E4 답을 받지 못한 납부 요청을 1초, 2초, 4초 뒤에 같은 번호로 다시 요청하고 그래도 모르면 멈춘다")
    void retriesThreeTimes() {
        ScheduledExecutorService executor = mock();
        List<Long> delays = new ArrayList<>();
        Deque<Runnable> waiting = new ArrayDeque<>();
        when(executor.schedule(any(Runnable.class), anyLong(), any())).thenAnswer(call -> {
            waiting.add(call.getArgument(0));
            delays.add(call.<TimeUnit>getArgument(2).toSeconds(call.getArgument(1)));
            return null;
        });

        new RetryArrearsPaymentRunner(requestArrearsPayment, executor)
                .onUnconfirmed(new RequestArrearsPayment.Unconfirmed("Q1"));
        while (!waiting.isEmpty()) {
            waiting.poll().run();
        }

        assertThat(delays).containsExactly(1L, 2L, 4L);
        verify(requestArrearsPayment, times(3)).execute("Q1");
    }

    @Test
    @DisplayName("F-BIL-06 E4 앱에서 알린 요청을 1초 뒤에 따로 도는 스레드가 다시 요청한다")
    void listensInApplication() {
        when(requestArrearsPayment.execute("Q1")).thenReturn(true);

        new ApplicationContextRunner()
                .withBean(RequestArrearsPayment.class, () -> requestArrearsPayment)
                .withUserConfiguration(RetryArrearsPaymentRunner.class)
                .run(context -> {
                    context.publishEvent(new RequestArrearsPayment.Unconfirmed("Q1"));
                    verify(requestArrearsPayment, never()).execute("Q1");
                    verify(requestArrearsPayment, timeout(5_000)).execute("Q1");
                });
    }
}
