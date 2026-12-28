package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.domain.bike.BikeLastSeenRepository;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@CopyTest
class ReceiveDeviceEventsConcurrencyTest {

    private static final long HOUR = 3_600_000;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    BikeCopyRepository bikes;

    @Autowired
    BikeLastSeenRepository lastSeen;

    @Autowired
    BikeUsageRepository usages;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void register() {
        device = TestDevice.on(BIKE);
        applyBikeChange.execute(device.asset(1));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 3, 1);
        fixture.restrict(BIKE, "LTE_FAULT", null, 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-16 같은 사건이 두 pod에 함께 와도 한 번만 저장하고, 해제 요청과 재고 변경도 한 번만 한다")
    void storesOnce() {
        ReceiveDeviceMessageCommand report = device.eventReport(
                3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR), TestEvent.lockWithoutRental(2, 3, HOUR));

        var outcomes = ConcurrentCalls.twice(() -> receiveDeviceEvents.execute(report));

        assertThat(outcomes).allSatisfy(outcome -> {
            assertThat(outcome.error()).isNull();
            assertThat(outcome.value().getAckSeq()).isEqualTo(2);
        });
        assertThat(fixture.count("device_event")).isEqualTo(2);
        assertReleasedOnce();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-16 7단계 이어지는 사건이 두 pod에 나뉘어 함께 와도 확인 순번은 끝까지 올라간다")
    void advancesTogether() {
        var outcomes = ConcurrentCalls.together(
                () -> receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR))),
                () -> receiveStatusReport.execute(statusReport()));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM device_cursor")).containsEntry("ack_seq", 2L);
        assertReleasedOnce();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-16 6단계 LTE 이상 해제와 자전거의 점검 전환이 함께 와도 서로 막지 않고 재고가 맞는다")
    void releasesWithBikeChange() {
        BikeSnapshot inspection =
                BikeSnapshot.of("001", BIKE, 2L, "INSPECTION", device.publicKey(), null, null, List.of());

        var outcomes = ConcurrentCalls.together(
                () -> receiveStatusReport.execute(statusReport()), () -> applyBikeChange.execute(inspection));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        // 풀린 뒤 점검으로 바뀌면 늘었다 줄고, 점검이 먼저면 바뀌지 않는다
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 3);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-16 6단계 마지막 수신 시각을 처음 넣는 메시지가 끝나기 전에도 사본 갱신이 이용 정보를 잠글 수 있다")
    void locksUsageDuringFirstMessage() {
        transactions.executeWithoutResult(message -> {
            lastSeen.touchIfNewer(BIKE, START);
            // 서로 기다리면 메시지가 사본을 잠그려 할 때 교착이 된다
            assertThat(CompletableFuture.supplyAsync(
                            () -> transactions.execute(change -> usages.lockAndFindIdleStation(BIKE))))
                    .succeedsWithin(Duration.ofSeconds(5));
        });
    }

    @Test
    @DisplayName("D-RNT-186 현재 단말로 판정한 보고를 처리하는 동안 단말이 교체되면 사건만 저장하고 새 단말의 값을 덮지 않는다")
    void keepsReplacingDevice() {
        TestDevice replacing = TestDevice.on(BIKE);
        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));
        TestEvent event = TestEvent.lockWithoutRental(2, 3, HOUR);
        Map<String, Object> replaced = device.statusBody(3, HOUR + 1, "OPEN", event);
        replaced.put("batteryPercent", 10);
        CountDownLatch isCursorLocked = new CountDownLatch(1);

        var outcomes = ConcurrentCalls.together(
                () -> transactions.execute(tx -> {
                    // 앞 단말의 보고는 키를 확인한 다음 이 행을 기다린다. 그 사이에 교체와 새 단말의 보고를 끝낸다
                    fixture.row("SELECT * FROM device_cursor FOR UPDATE");
                    isCursorLocked.countDown();
                    waitUntilSomeoneIsBlocked();
                    return CompletableFuture.supplyAsync(() -> replaceWith(replacing))
                            .join();
                }),
                () -> {
                    isCursorLocked.await();
                    return receiveStatusReport.execute(device.message(replaced, event));
                });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(outcomes.getLast().value().getAckSeq()).isEqualTo(2);
        assertThat(fixture.count("device_event")).isEqualTo(2);
        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("is_locked", true)
                .containsEntry("battery_percent", 80);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("D-RNT-186 현재 단말로 판정하고 값을 반영하는 동안에는 단말 교체가 기다린다")
    void blocksReplacementWhileApplying() {
        TestDevice replacing = TestDevice.on(BIKE);
        byte[] key = Base64.getDecoder().decode(device.publicKey());

        CompletableFuture<Boolean> replacement = transactions.execute(message -> {
            assertThat(bikes.lockIfCurrentKey(BIKE, key)).isTrue();
            CompletableFuture<Boolean> change =
                    CompletableFuture.supplyAsync(() -> applyBikeChange.execute(replacing.asset(2)));
            waitUntilSomeoneIsBlocked();
            return change;
        });

        assertThat(replacement).succeedsWithin(Duration.ofSeconds(5)).isEqualTo(true);
        assertThat(transactions.<Boolean>execute(message -> bikes.lockIfCurrentKey(BIKE, key)))
                .isFalse();
    }

    private ReceiveDeviceMessageResult replaceWith(TestDevice replacing) {
        applyBikeChange.execute(replacing.assetReplacing(device, START.plusDays(1), 2));
        return receiveStatusReport.execute(replacing.message(replacing.statusBody(1, 60_000, "LOCKED")));
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }

    private ReceiveDeviceMessageCommand statusReport() {
        TestEvent event = TestEvent.lockWithoutRental(2, 3, HOUR);
        return device.message(device.statusBody(3, HOUR + 1, "LOCKED", event), event);
    }

    private void assertReleasedOnce() {
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 4);
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("clear_seq", 2L);
    }
}
