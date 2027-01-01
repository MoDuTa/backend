package com.moduta.account;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.staff.RecheckManualCheck;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/** F-ACC-25·26 수동 재확인과 F-ACC-31 수동 확인 건 조회의 시도 횟수를 대조한다. */
abstract class ManualRecheckSupport extends StaffIntegrationSupport {
    @Autowired
    RecheckManualCheck recheck;

    @MockitoSpyBean
    IdempotentExecutor idem;

    // 이전 UNKNOWN 결과를 유지한 채, 선점 커밋 뒤 외부 호출 직전에 두 번 연속 중단한다.
    void interruptTwice(StaffActor operator, String check, String reason, Runnable expire) throws Exception {
        var last = jdbc.sql("SELECT last_checked_at FROM manual_check WHERE last_result='UNKNOWN'")
                .query(java.sql.Timestamp.class)
                .single();
        doAnswer(invocation -> {
                    invocation.callRealMethod();
                    throw new IllegalStateException("interrupted after claim");
                })
                .when(idem)
                .execute(eq("API-ACC-75"), any(), any(), any());
        try {
            for (int count = 1; count <= 2; count++) {
                var token =
                        IdempotencyKey.of(id(), RequestActor.user(operator.id()), null, Map.of("manualCheckId", check));
                assertThatThrownBy(() -> recheck.execute(operator, token, check, reason))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("interrupted after claim");
                assertCount(operator, check, "OPEN", count);
                expire.run();
                assertCount(operator, check, "OPEN", count);
                assertThat(jdbc.sql("SELECT last_checked_at FROM manual_check WHERE last_result='UNKNOWN'")
                                .query(java.sql.Timestamp.class)
                                .single())
                        .isEqualTo(last);
            }
        } finally {
            reset(idem);
        }
    }

    // 선점 SQL은 실행하되 커밋 전에 실패시켜 이전 선점과 횟수가 함께 복구되는지 확인한다.
    void rollbackRecovery(StaffActor operator, String check, String reason) throws Exception {
        var token = IdempotencyKey.of(id(), RequestActor.user(operator.id()), null, Map.of("manualCheckId", check));
        doAnswer(invocation -> {
                    Supplier<IdempotentResponse> action = invocation.getArgument(3);
                    return idem.execute("API-ACC-75", token, reason, () -> {
                        assertThat(action.get().isConfirmed()).isFalse();
                        assertThat(jdbc.sql("SELECT recheck_count FROM manual_check")
                                        .query(Integer.class)
                                        .single())
                                .isOne();
                        throw new IllegalStateException("claim rollback");
                    });
                })
                .doCallRealMethod()
                .when(idem)
                .execute(eq("API-ACC-75"), any(), any(), any());
        assertThatThrownBy(() -> recheck.execute(operator, token, check, reason))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("claim rollback");
        assertCount(operator, check, "OPEN", 0);
    }

    final CountDownLatch firstStarted = new CountDownLatch(1);
    final CountDownLatch returnLate = new CountDownLatch(1);
    final CountDownLatch recovered = new CountDownLatch(1);
    final CountDownLatch finishRecovery = new CountDownLatch(1);

    void await(CountDownLatch latch) throws InterruptedException {
        assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
    }

    // 서로 다른 키로 동시에 회수한다. 새 호출이 대기하는 동안 이전 호출의 응답을 돌려준다.
    void raceRecovery(Callable<ResultActions> first, Callable<ResultActions> retry, Runnable expire) throws Exception {
        try (var pool = Executors.newFixedThreadPool(3)) {
            var stale = pool.submit(first);
            var retries = new ExecutorCompletionService<ResultActions>(pool);
            try {
                await(firstStarted);
                expire.run();
                var start = new CyclicBarrier(2);
                for (int i = 0; i < 2; i++) {
                    retries.submit(() -> {
                        start.await(5, TimeUnit.SECONDS);
                        return retry.call();
                    });
                }
                await(recovered);
                assertInProgress(nextResponse(retries));
                returnLate.countDown();
                assertInProgress(stale.get(5, TimeUnit.SECONDS));
            } finally {
                returnLate.countDown();
                finishRecovery.countDown();
            }
            nextResponse(retries)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("CONFIRMED"))
                    .andExpect(jsonPath("$.data.recheckCount").value(2));
        }
    }

    private ResultActions nextResponse(CompletionService<ResultActions> retries) throws Exception {
        var response = retries.poll(5, TimeUnit.SECONDS);
        assertThat(response).as("회수 경쟁 요청 응답").isNotNull();
        return response.get();
    }

    private void assertInProgress(ResultActions response) throws Exception {
        response.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACC_MANUAL_CHECK_IN_PROGRESS"));
    }

    void assertCount(StaffActor operator, String check, String state, int count) throws Exception {
        assertThat(jdbc.sql("SELECT recheck_count FROM manual_check WHERE manual_check_id=? AND status=?")
                        .params(check, state)
                        .query(Integer.class)
                        .single())
                .isEqualTo(count);
        String path = "/ops/account/manual-checks";
        mvc.perform(get(path).param("status", state).with(as(operator)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].manualCheckId").value(check))
                .andExpect(jsonPath("$.data[0].recheckCount").value(count));
        mvc.perform(get(path + "/{id}", check).with(as(operator)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recheckCount").value(count));
    }
}
