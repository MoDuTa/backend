package com.moduta.prediction.application.refresh;

import static com.moduta.prediction.RefreshScenario.at;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.application.port.PredictionApiPort;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.CallReason;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PRD-05의 겹침: 두 pod, 늦은 응답과 다음 회차, 함께 끝나는 세 호출 */
@PredictionTest
class RefreshConcurrencyTest {

    @Autowired
    RefreshScenario scenario;

    @Autowired
    RefreshForecasts refreshForecasts;

    @Autowired
    CallFinisher finisher;

    @Autowired
    FieldOpsPort fieldOps;

    @Autowired
    PredictionApiPort api;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Rows rows;

    @BeforeEach
    void reset() {
        scenario.reset();
    }

    @RepeatedTest(3)
    @DisplayName("F-PRD-05 E3 두 pod가 함께 시작해도 한 pod만 부르고 이벤트도 한 번만 나간다")
    void runsOnce() {
        scenario.passUntil(at("09:07:30"));
        assertThat(ConcurrentCalls.twice(() -> {
                    refreshForecasts.execute();
                    return true;
                }))
                .extracting(Outcome::error)
                .containsOnlyNulls();

        verify(fieldOps, times(1)).getCenters();
        verify(api, times(1)).findBundleVersion();
        verify(api, times(1)).forecast(any());
        verify(api, times(1)).mileage(any());
        verify(api, times(1)).truck(any());
        assertThat(rows.count("refresh_run")).isEqualTo(1);
        assertThat(rows.texts("SELECT DISTINCT status FROM refresh_call")).containsExactly("SUCCEEDED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-PRD-01")).hasSize(1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-PRD-02")).hasSize(2);
    }

    @Test
    @DisplayName("D-PRD-18 다음 회차가 닫은 뒤에 온 마일리지 응답은 버린다. 닫은 회차에는 정책과 이벤트가 남지 않는다")
    void dropsLateAnswer() throws Exception {
        CountDownLatch called = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        var normal = scenario.mileages;
        scenario.mileages = request -> {
            called.countDown();
            await(answer);
            return normal.apply(request);
        };
        CompletableFuture<Void> late = CompletableFuture.runAsync(() -> scenario.refresh("08:30"));
        assertThat(called.await(20, TimeUnit.SECONDS)).isTrue();
        scenario.mileages = normal;
        scenario.refresh("08:40");
        answer.countDown();
        late.get(20, TimeUnit.SECONDS);

        assertThat(rows.texts("""
                SELECT to_char(base_at AT TIME ZONE 'Asia/Seoul', 'HH24:MI') || ' ' || status || coalesce(' ' || reason, '')
                FROM refresh_call WHERE api_type = 'MILEAGE' ORDER BY base_at
                """)).containsExactly("08:30 FAILED ABANDONED", "08:40 SUCCEEDED");
        assertThat(rows.texts(
                        "SELECT DISTINCT to_char(base_at AT TIME ZONE 'Asia/Seoul', 'HH24:MI') FROM mileage_policy"))
                .containsExactly("08:40");
        assertThat(OutboxEvents.ofType(jdbc, "EV-PRD-01")).hasSize(1);
        assertThat(rows.texts("SELECT refresh_status FROM prediction_api_state WHERE api_type = 'MILEAGE'"))
                .containsExactly("FRESH");
        assertThat(rows.texts("SELECT DISTINCT status FROM refresh_run")).containsExactly("FINISHED");
    }

    @Test
    @DisplayName("D-PRD-18 다음 회차가 닫았으면 아직 10분 안에 온 응답도 버린다")
    void dropsAnswerAfterClose() {
        var normal = scenario.mileages;
        scenario.mileages = request -> {
            scenario.passUntil(at("08:37:30"));
            finisher.closeBefore(at("08:40"));
            return normal.apply(request);
        };
        scenario.refresh("08:30");

        assertThat(rows.texts("SELECT status || ' ' || reason FROM refresh_call WHERE api_type = 'MILEAGE'"))
                .containsExactly("FAILED ABANDONED");
        assertThat(rows.count("mileage_policy")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-PRD-01")).isEmpty();
    }

    @RepeatedTest(5)
    @DisplayName("D-PRD-18 응답 저장과 다음 회차의 닫기가 겹쳐도 하나만 된다. 닫혔으면 이벤트가 없고 저장됐으면 하나다")
    void savesOrCloses() {
        CyclicBarrier together = new CyclicBarrier(2);
        var normal = scenario.mileages;
        scenario.mileages = request -> {
            var reply = normal.apply(request);
            await(together);
            return reply;
        };
        assertThat(ConcurrentCalls.together(
                        () -> {
                            scenario.refresh("08:30");
                            return true;
                        },
                        () -> {
                            await(together);
                            finisher.closeBefore(at("08:40"));
                            return true;
                        }))
                .extracting(Outcome::error)
                .containsOnlyNulls();

        String status = rows.texts(
                        "SELECT status || coalesce(' ' || reason, '') FROM refresh_call WHERE api_type = 'MILEAGE'")
                .getFirst();
        int saved = status.equals("SUCCEEDED") ? 1 : 0;
        assertThat(status).isIn("SUCCEEDED", "FAILED ABANDONED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-PRD-01")).hasSize(saved);
        assertThat(rows.count("mileage_policy")).isEqualTo(3 * saved);
        assertThat(rows.texts("SELECT status FROM refresh_run")).containsExactly("FINISHED");
    }

    @RepeatedTest(5)
    @DisplayName("ERD 3.9 마지막 두 호출이 함께 끝나도 회차는 닫히고 경보는 한 건으로 모은다")
    void closesRunOnce() {
        scenario.refresh("08:00");
        scenario.run("INSERT INTO refresh_run (base_at, started_at) VALUES ('%s', '%s')"
                .formatted(at("08:30"), at("08:27:30")));
        scenario.run("""
                INSERT INTO refresh_call (base_at, api_type, request_id, policy_seq, bundle_version, request_type)
                VALUES ('%1$s', 'FORECAST', 'R1', 9, 'B', NULL), ('%1$s', 'MILEAGE', 'R2', 9, 'B', NULL),
                       ('%1$s', 'TRUCK', 'R3', 9, 'B', 'TRUCK_TARGETS')
                """.formatted(at("08:30")));
        finisher.fail(
                at("08:30"), ApiType.FORECAST, CallReason.API_ERROR, RefreshScenario.failed(CallReason.API_ERROR));
        assertThat(ConcurrentCalls.together(() -> finish(ApiType.MILEAGE), () -> finish(ApiType.TRUCK)))
                .extracting(Outcome::error)
                .containsOnlyNulls();

        assertThat(rows.texts("SELECT DISTINCT status FROM refresh_run")).containsExactly("FINISHED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")
                        .getFirst()
                        .payload()
                        .get("params")
                        .get("apis"))
                .hasSize(3);
    }

    @Test
    @DisplayName("ERD 3.10 저장하다가 실패하면 이벤트도 남지 않고, 호출은 진행 중으로 남아 다음 회차가 닫는다")
    void rollsBackTogether() {
        var normal = scenario.mileages;
        // 정책과 이벤트를 넣은 뒤 호출을 끝낼 때 DB 제약에 걸린다
        scenario.mileages =
                request -> new ApiReply<>(1, -1, normal.apply(request).answers(), null);
        scenario.refresh("08:30");

        assertThat(rows.texts("SELECT status FROM refresh_call WHERE api_type = 'MILEAGE'"))
                .containsExactly("RUNNING");
        assertThat(rows.count("mileage_policy")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-PRD-01")).isEmpty();
        assertThat(OutboxEvents.ofType(jdbc, "EV-PRD-02")).hasSize(2);

        scenario.mileages = normal;
        scenario.refresh("08:40");
        assertThat(
                        rows.texts(
                                "SELECT status || coalesce(reason, '') FROM refresh_call WHERE api_type = 'MILEAGE' ORDER BY base_at"))
                .containsExactly("FAILEDABANDONED", "SUCCEEDED");
    }

    private boolean finish(ApiType type) {
        finisher.fail(at("08:30"), type, CallReason.API_ERROR, RefreshScenario.failed(CallReason.API_ERROR));
        finisher.closeRun(at("08:30"));
        return true;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
