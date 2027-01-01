package com.moduta.rental.regional.application.watch;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveStatusReport;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.field.ApplyScan;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.application.field.dto.ApplyScanCommand;
import com.moduta.rental.regional.application.field.dto.ScanType;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RNT-20이 대여, 스캔, 상태 보고, 다른 pod와 겹치는 경우. 자전거는 하루 전에 대기가 된 뒤로 보고가 없다. */
@RentTest
class WatchConcurrencyTest {

    @Autowired
    ConvertLostBikes convertLostBikes;

    @Autowired
    AssignLteFaults assignLteFaults;

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    ApplyScan applyScan;

    @Autowired
    BikeLocks bikes;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    RentScenario rents;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void prepare() {
        device = rents.prepare();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-20 2단계, D-RNT-140 두 pod가 함께 돌아도 자동 분실, 점검 지정, 재고 이벤트는 한 번이다")
    void losesOnce() {
        assertNoErrors(ConcurrentCalls.twice(this::convert));

        assertLost();
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("is_signal_lost", true);
        assertThat(fixture.count("bike_usage_history WHERE cause_type = 'AUTO_LOST'"))
                .isOne();
        assertThat(OutboxEvents.all(fixture.jdbc()))
                .extracting(OutboxEvents.Saved::eventType)
                .containsExactlyInAnyOrder("EV-RNT-10", "EV-RNT-05");
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-20 3단계, D-RNT-140 두 pod가 함께 돌아도 LTE 이상 지정과 재고 이벤트는 한 번이다")
    void assignsOnce() {
        assertNoErrors(ConcurrentCalls.twice(this::assign));

        assertThat(fixture.row("SELECT * FROM usage_restriction")).containsEntry("set_seq", 1L);
        assertThat(availableCount()).isZero();
        assertThat(OutboxEvents.all(fixture.jdbc()))
                .extracting(OutboxEvents.Saved::eventType)
                .containsExactlyInAnyOrder("EV-RNT-10", "EV-RNT-05");
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-20 E3 자동 분실과 대여 승인이 함께 오면 하나만 되고 재고는 한 번만 줄어든다")
    void yieldsToRent() {
        String id = rents.issueTicket(USER);
        SignedText response = rents.response(device, id, 1, nonce(1));

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(this::convert, () -> {
            rents.approve(USER, id, response);
            return true;
        });

        assertThat(outcomes.getFirst().error()).isNull();
        boolean isApproved = outcomes.getLast().error() == null;
        if (isApproved) {
            assertThat(FieldSetup.usage(fixture.jdbc()))
                    .containsEntry("usage_status", "RENT_PENDING")
                    .containsEntry("rent_request_id", id);
            assertThat(fixture.count("usage_restriction")).isZero();
        } else {
            // 승인 요청도 단말 증거라 신호 끊김 표시는 꺼졌을 수 있다
            assertLost();
        }
        assertThat(availableCount()).isZero();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-20 E3 자동 분실과 수거 스캔이 함께 오면 어느 순서든 차량에 실린 것으로 끝나거나 수거를 거절하고, 재고는 한 번만 줄어든다")
    void yieldsToCollect() {
        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(this::convert, this::collect);

        assertNoErrors(outcomes);
        if (Boolean.TRUE.equals(outcomes.getLast().value())) {
            assertThat(FieldSetup.usage(fixture.jdbc()))
                    .containsEntry("usage_status", "IN_TRANSIT")
                    .containsEntry("lost_cause", null);
            assertThat(fixture.count("usage_restriction")).isZero();
        } else {
            assertLost();
        }
        assertThat(availableCount()).isZero();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-20 E3 자동 분실이 자전거를 기다리는 사이 수거되면 분실로 바꾸지 않는다")
    void rechecksStatus() {
        runWhileLocked(this::convert, () -> assertThat(collect()).isTrue());

        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IN_TRANSIT")
                .containsEntry("is_signal_lost", false);
        assertThat(fixture.count("usage_restriction")).isZero();
    }

    @Test
    @DisplayName("F-RNT-20 E3 자동 분실이 자전거를 기다리는 사이 상태 보고가 오면 분실로 바꾸지 않는다")
    void rechecksEvidence() {
        ReceiveDeviceMessageCommand report = report();

        runWhileLocked(this::convert, () -> receiveStatusReport.execute(report));

        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("is_signal_lost", false);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
        assertThat(availableCount()).isOne();
    }

    @Test
    @DisplayName("F-RNT-20 3단계 LTE 이상 지정이 자전거를 기다리는 사이 상태 보고가 오면 지정하지 않는다")
    void rechecksLteEvidence() {
        ReceiveDeviceMessageCommand report = report();

        runWhileLocked(this::assign, () -> receiveStatusReport.execute(report));

        assertThat(fixture.count("usage_restriction")).isZero();
        assertThat(availableCount()).isOne();
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-20 E2 LTE 이상 지정과 LTE 복구가 함께 와도 지정이 남지 않고 재고가 맞는다")
    void leavesNoLteFault() {
        ReceiveDeviceMessageCommand report = report();

        assertNoErrors(ConcurrentCalls.together(this::assign, () -> {
            receiveStatusReport.execute(report);
            return true;
        }));

        assertThat(fixture.count("usage_restriction WHERE status = 'ACTIVE'")).isZero();
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("lte_fault_at", null);
        assertThat(availableCount()).isOne();
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-20 2·3단계 자동 분실과 LTE 이상 지정이 함께 돌아도 서로 막지 않고 재고는 한 번만 줄어든다")
    void losesAndAssigns() {
        assertNoErrors(ConcurrentCalls.together(this::convert, this::assign));

        boolean isLteFaultFirst = FieldSetup.usage(fixture.jdbc()).get("lte_fault_at") != null;
        assertLostWith(isLteFaultFirst ? List.of("COMM_FAULT", "LTE_FAULT") : List.of("COMM_FAULT"));
    }

    @Test
    @DisplayName("F-RNT-20 2·3단계 자동 분실이 자전거를 기다리는 사이 LTE 이상이 지정되면 분실로 바꾸고 두 지정이 모두 남는다")
    void losesAfterLteFault() {
        runWhileLocked(this::convert, this::assign);

        assertLostWith(List.of("COMM_FAULT", "LTE_FAULT"));
    }

    @Test
    @DisplayName("F-RNT-20 2·3단계, D-RNT-241 LTE 이상 지정이 자전거를 기다리는 사이 자동 분실되면 바뀐 때부터 25분을 다시 세므로 지정하지 않는다")
    void skipsLteFaultAfterLoss() {
        runWhileLocked(this::assign, this::convert);

        assertLostWith(List.of("COMM_FAULT"));
    }

    private boolean convert() {
        convertLostBikes.execute();
        return true;
    }

    private boolean assign() {
        assignLteFaults.execute();
        return true;
    }

    private boolean collect() {
        return applyScan
                        .execute(ApplyScanCommand.builder()
                                .bikeNo(BIKE)
                                .scanId("S1")
                                .scanType(ScanType.COLLECT)
                                .stationId(STATION)
                                .scannedAt(OffsetDateTime.ofInstant(clock.instant(), START.getOffset()))
                                .build())
                        .rejectCode()
                == null;
    }

    private ReceiveDeviceMessageCommand report() {
        return device.message(device.statusBody(BOOT, rents.elapsed(), "LOCKED"));
    }

    /** 다른 처리가 자전거를 잠그고 {@code change}를 하는 동안 주기 작업이 그 잠금을 기다리게 한다. */
    private void runWhileLocked(Runnable job, Runnable change) {
        CountDownLatch isLocked = new CountDownLatch(1);
        assertNoErrors(ConcurrentCalls.together(
                () -> transaction.execute(status -> {
                    assertThat(bikes.lock(BIKE)).isPresent();
                    isLocked.countDown();
                    waitUntilSomeoneIsBlocked();
                    change.run();
                    return true;
                }),
                () -> {
                    isLocked.await();
                    job.run();
                    return true;
                }));
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }

    private void assertLost() {
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("lost_cause", "AUTO");
        assertThat(availableCount()).isZero();
    }

    private void assertLostWith(List<String> reasonTypes) {
        assertLost();
        assertThat(fixture.texts("SELECT reason_type FROM usage_restriction ORDER BY reason_type"))
                .isEqualTo(reasonTypes);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
    }

    private int availableCount() {
        return (int) fixture.row("SELECT * FROM station_stock").get("available_count");
    }

    private static void assertNoErrors(List<Outcome<Boolean>> outcomes) {
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
    }
}
