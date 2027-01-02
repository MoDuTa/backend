package com.moduta.rental.regional.application.station;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.port.StationStockEventPort;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RNT-30이 자전거 사본 반영, 다른 pod와 겹치는 경우. 대여소에 빌릴 수 있는 자전거가 한 대 있다. */
@CopyTest
class ResendStationStocksConcurrencyTest {

    @Autowired
    ResendStationStocks resendStationStocks;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @MockitoSpyBean
    StationStockEventPort events;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void place() {
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.placeIdle(BIKE, STATION);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-30 3단계, D-RNT-140 두 pod가 함께 다시 세어도 차수는 한 번만 오르고 이벤트와 이상 건도 하나다")
    void correctsOnce() {
        fixture.setStock(STATION, 3, 1);

        assertNoErrors(ConcurrentCalls.twice(this::resend));

        assertStock(1, 2);
        assertThat(stockEvents()).hasSize(1);
        assertThat(fixture.count("anomaly")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-30 1단계 두 pod가 재고 행이 없는 대여소를 함께 세어도 행과 이벤트는 하나다")
    void createsOnce() {
        assertNoErrors(ConcurrentCalls.twice(this::resend));

        assertStock(1, 1);
        assertThat(stockEvents()).hasSize(1);
        assertThat(fixture.count("anomaly")).isOne();
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-30 E1 다시 세기와 점검 전환이 함께 와도 수량과 차수가 맞고 어긋났다고 보지 않는다")
    void countsBeforeOrAfterChange() {
        fixture.setStock(STATION, 1, 1);

        assertNoErrors(ConcurrentCalls.together(this::resend, this::inspect));

        assertStock(0, 2);
        assertThat(fixture.count("anomaly")).isZero();
        // 다시 보낸 것이 앞이면 1대·차수 1, 뒤면 0대·차수 2다
        assertThat(stockEvents())
                .extracting(event -> event.payload().get("stockSeq").asLong() + ":"
                        + event.payload().get("availableCount").asInt())
                .hasSize(2)
                .contains("2:0")
                .isSubsetOf("1:1", "2:0");
    }

    @Test
    @DisplayName("F-RNT-30 E1 재고를 바꾸는 중인 기능이 있으면 끝나기를 기다렸다가 커밋된 자전거로 센다")
    void countsAfterWaiting() {
        fixture.setStock(STATION, 1, 1);
        CountDownLatch isChanged = new CountDownLatch(1);

        assertNoErrors(ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    boolean isApplied = inspect();
                    isChanged.countDown();
                    waitUntilSomeoneIsBlocked();
                    return isApplied;
                }),
                () -> {
                    isChanged.await();
                    return resend();
                }));

        assertStock(0, 2);
        assertThat(fixture.count("anomaly")).isZero();
        assertThat(stockEvents().getLast().payload().get("isResend").asBoolean())
                .isTrue();
    }

    @Test
    @DisplayName("F-RNT-30 E1, D-RNT-107 0대로 어긋난 재고를 바로잡는 중에 자전거가 나가도 나간 자전거를 재고에 남기지 않는다")
    void decreasesAfterCorrection() {
        fixture.setStock(STATION, 0, 5);
        CountDownLatch isCounted = new CountDownLatch(1);
        doAnswer(invocation -> {
                    Object result = invocation.callRealMethod();
                    if (isCounted.getCount() > 0) {
                        isCounted.countDown();
                        waitUntilSomeoneIsBlocked();
                    }
                    return result;
                })
                .when(events)
                .publishChanged(any());

        assertNoErrors(ConcurrentCalls.together(this::resend, () -> {
            isCounted.await();
            return inspect();
        }));

        assertStock(0, 7);
        assertThat(stockEvents())
                .extracting(event -> event.payload().get("availableCount").asInt())
                .containsExactly(1, 0);
    }

    @Test
    @DisplayName("F-RNT-30 E1, D-RNT-107 재고 행이 없는 대여소에서 자전거가 나가는 중이면 끝나기를 기다렸다가 센다")
    void waitsForDecreaseWithoutRow() {
        CountDownLatch isChanged = new CountDownLatch(1);
        CountDownLatch isResent = new CountDownLatch(1);

        assertNoErrors(ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    boolean isApplied = inspect();
                    isChanged.countDown();
                    await().pollInSameThread()
                            .atMost(Duration.ofSeconds(5))
                            .until(() -> isResent.getCount() == 0 || isSomeoneBlocked());
                    return isApplied;
                }),
                () -> {
                    isChanged.await();
                    boolean isDone = resend();
                    isResent.countDown();
                    return isDone;
                }));

        assertStock(0, 0);
        assertThat(stockEvents()).isEmpty();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-30 E1, D-RNT-107 재고 행이 없는 대여소에서 다시 세기와 점검 전환이 함께 와도 나간 자전거를 재고에 남기지 않는다")
    void decreasesWithoutRow() {
        assertNoErrors(ConcurrentCalls.together(this::resend, this::inspect));

        // 점검 전환이 앞이면 셀 자전거가 없어 차수 0, 다시 세기가 앞이면 1대로 바로잡은 뒤 줄여 차수 2다
        assertThat(fixture.row("SELECT * FROM station_stock"))
                .containsEntry("available_count", 0)
                .extractingByKey("stock_seq")
                .isIn(0L, 2L);
    }

    private boolean resend() {
        resendStationStocks.execute();
        return true;
    }

    private boolean inspect() {
        return applyBikeChange.execute(bike(BIKE, 2, "INSPECTION"));
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread().atMost(Duration.ofSeconds(5)).until(this::isSomeoneBlocked);
    }

    private boolean isSomeoneBlocked() {
        return fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0;
    }

    private List<OutboxEvents.Saved> stockEvents() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05");
    }

    private void assertStock(int availableCount, long stockSeq) {
        assertThat(fixture.row("SELECT * FROM station_stock"))
                .containsEntry("available_count", availableCount)
                .containsEntry("stock_seq", stockSeq);
    }

    private static void assertNoErrors(List<? extends Outcome<?>> outcomes) {
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
    }
}
