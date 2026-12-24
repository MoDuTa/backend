package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.station.StationStockRepository;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@CopyTest
class ApplyBikeChangeConcurrencyTest {

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    BikeUsageRepository usages;

    @Autowired
    StationStockRepository stocks;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    CopyFixture fixture;

    @RepeatedTest(10)
    @DisplayName("F-RNT-26 2단계 같은 변경을 두 pod가 함께 받아도 재고와 이벤트는 한 번만 바뀐다")
    void appliesOnce() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 3, 1);

        var outcomes = ConcurrentCalls.twice(() -> applyBikeChange.execute(bike(BIKE, 2, "INSPECTION")));

        assertThat(outcomes).extracting(outcome -> outcome.value()).containsExactlyInAnyOrder(true, false);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-26 2단계 처음 받는 자전거의 두 버전이 함께 와도 큰 버전이 남고 이용 정보는 하나다")
    void createsOnce() {
        var outcomes = ConcurrentCalls.together(
                () -> applyBikeChange.execute(bike(BIKE, 1, "ACTIVE")),
                () -> applyBikeChange.execute(bike(BIKE, 2, "INSPECTION")));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM bike_copy")).containsEntry("bike_version", 2L);
        assertThat(fixture.count("bike_usage_history")).isOne();
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-26 1단계 대여 선점과 점검 전환이 함께 와도 그 자전거를 재고에서 두 번 빼지 않는다")
    void countsOnceWithRent() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 3, 1);

        var outcomes = ConcurrentCalls.together(
                () -> applyBikeChange.execute(bike(BIKE, 2, "INSPECTION")), () -> transaction.execute(tx -> occupy()));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
    }

    @Test
    @DisplayName("D-RNT-108 이용 정보를 잠근 뒤 사용 제한을 남기는 기능과 함께 와도 서로 기다리다 멈추지 않는다")
    void doesNotDeadlockWithRestriction() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 3, 1);
        CountDownLatch isUsageLocked = new CountDownLatch(1);

        var outcomes = ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    usages.lockAndFindIdleStation(BIKE);
                    isUsageLocked.countDown();
                    waitUntilSomeoneIsBlocked();
                    fixture.restrict(BIKE, "BREAKDOWN_REPORT", null, 3);
                    return stocks.decreaseIfAvailable(STATION, START).isPresent();
                }),
                () -> {
                    isUsageLocked.await();
                    return applyBikeChange.execute(bike(BIKE, 2, "INSPECTION"));
                });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }

    /** 대여 승인의 선점처럼 이용 정보를 잠근 뒤 운영 상태를 보고 대기에서 뺀다. */
    private boolean occupy() {
        if (usages.lockAndFindIdleStation(BIKE).isEmpty()
                || fixture.count("bike_copy WHERE operation_status = 'ACTIVE'") == 0) {
            return false;
        }
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'RENT_PENDING', rent_request_id = 'R1' WHERE bike_no = ?")
                .param(BIKE)
                .update();
        return stocks.decreaseIfAvailable(STATION, START).isPresent();
    }
}
