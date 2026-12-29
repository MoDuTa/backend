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

import com.moduta.billing.application.pass.RequestOrderPayment;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.QueryTimeoutException;

class RetryOrderPaymentRunnerTest {

    private final RequestOrderPayment requestOrderPayment = mock();
    private final ScheduledExecutorService executor = mock();
    private final List<Long> delays = new ArrayList<>();
    private final Deque<Runnable> waiting = new ArrayDeque<>();
    private final RetryOrderPaymentRunner runner = new RetryOrderPaymentRunner(requestOrderPayment, executor);

    @BeforeEach
    void recordSchedules() {
        when(executor.schedule(any(Runnable.class), anyLong(), any())).thenAnswer(call -> {
            waiting.add(call.getArgument(0));
            delays.add(call.<TimeUnit>getArgument(2).toSeconds(call.getArgument(1)));
            return null;
        });
    }

    @Test
    @DisplayName("F-BIL-02 E3 답을 받지 못한 주문을 1초, 2초, 4초 뒤에 다시 요청하고 그래도 모르면 멈춘다")
    void retriesThreeTimes() {
        when(requestOrderPayment.execute("O1")).thenReturn(false);

        runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O1"));
        runAll();

        assertThat(delays).containsExactly(1L, 2L, 4L);
        verify(requestOrderPayment, times(3)).execute("O1");
    }

    @Test
    @DisplayName("F-BIL-02 E3 답을 받으면 더 요청하지 않는다")
    void stopsWhenConfirmed() {
        when(requestOrderPayment.execute("O1")).thenReturn(false, true);

        runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O1"));
        runAll();

        assertThat(delays).containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("F-BIL-02 E3 저장하지 못한 차례가 있어도 다음 차례를 이어서 하고, 다른 주문에 영향을 주지 않는다")
    void continuesAfterError() {
        when(requestOrderPayment.execute("O1"))
                .thenThrow(new QueryTimeoutException("응답 없음"))
                .thenReturn(true);
        when(requestOrderPayment.execute("O2")).thenReturn(true);

        runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O1"));
        runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O2"));
        runAll();

        verify(requestOrderPayment, times(2)).execute("O1");
        verify(requestOrderPayment, times(1)).execute("O2");
    }

    @Test
    @DisplayName("F-BIL-02 E3 다시 요청하는 동안 같은 주문이 또 들어와도 한 벌만 돌리고, 끝난 뒤에는 다시 받는다")
    void retriesOnePerOrder() {
        when(requestOrderPayment.execute("O1")).thenReturn(true);

        runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O1"));
        runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O1"));
        assertThat(waiting).hasSize(1);
        runAll();

        runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O1"));
        assertThat(waiting).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-02 E3 다시 요청하는 주문이 1,000건이면 새 주문은 받지 않고, 줄어들면 다시 받는다")
    void limitsOrders() {
        when(requestOrderPayment.execute(any())).thenReturn(true);
        for (int number = 0; number <= 1_000; number++) {
            runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O" + number));
        }
        assertThat(waiting).hasSize(1_000);
        runAll();

        runner.onUnconfirmed(new RequestOrderPayment.Unconfirmed("O1000"));
        assertThat(waiting).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-02 E3 앱에서 알린 주문을 1초 뒤에 따로 도는 스레드가 다시 요청한다")
    void listensInApplication() {
        when(requestOrderPayment.execute("O1")).thenReturn(true);

        new ApplicationContextRunner()
                .withBean(RequestOrderPayment.class, () -> requestOrderPayment)
                .withUserConfiguration(RetryOrderPaymentRunner.class)
                .run(context -> {
                    context.publishEvent(new RequestOrderPayment.Unconfirmed("O1"));
                    verify(requestOrderPayment, never()).execute("O1");
                    verify(requestOrderPayment, timeout(5_000)).execute("O1");
                });
    }

    private void runAll() {
        while (!waiting.isEmpty()) {
            waiting.poll().run();
        }
    }
}
