package com.moduta.rental.regional.application.watch;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.reason;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.application.port.BikeRestrictionEventPort;
import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RNT-20 반영되지 않은 요청. 09:00에 통신 이상을 지정했다. */
@CopyTest
class ResendRestrictionsTest {

    private static final String OTHER_BIKE = "001-000002";

    @Autowired
    ResendRestrictions resendRestrictions;

    @Autowired
    ConvertLostBikes convertLostBikes;

    @Autowired
    InspectionRequests inspections;

    @Autowired
    UsageRestrictionRepository restrictions;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @MockitoSpyBean
    BikeRestrictionEventPort events;

    @MockitoSpyBean
    NotificationEventPort notifications;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void request() {
        request(BIKE, "COMM_FAULT");
    }

    @Test
    @DisplayName("F-RNT-20, D-RNT-118 bike가 10분 넘게 반영하지 않은 지정을 처음과 같은 내용으로 10분마다 다시 보내고, 반영하면 그친다")
    void resendsSet() {
        runAfter(Duration.ofMinutes(10).minusSeconds(1), 1);
        runAfter(Duration.ofMinutes(10), 2);
        runAfter(Duration.ofMinutes(20).minusSeconds(1), 2);
        runAfter(Duration.ofMinutes(20), 3);

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .extracting(OutboxEvents.Saved::payload)
                .containsOnly(json("""
                        {"bikeNo":"001-000001","reasonType":"COMM_FAULT","action":"SET","setSeq":1,
                         "occurredAt":"2026-12-24T09:00:00+09:00"}
                        """));

        applyBikeChange.execute(bike(BIKE, 2, "INSPECTION", reason("COMM_FAULT", null, 1, true)));
        runAfter(Duration.ofHours(2), 3);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-20, D-RNT-118 반영되지 않은 해제도 해제에 담은 순번과 시각으로 다시 보낸다")
    void resendsClear() {
        request(BIKE, "LTE_FAULT");
        applyBikeChange.execute(bike(BIKE, 2, "INSPECTION", reason("COMM_FAULT", null, 1, true)));
        clock.advance(Duration.ofMinutes(5));
        clearLteFault(BIKE, START.plusMinutes(5));

        runAfter(Duration.ofMinutes(15), 4);

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10").subList(2, 4))
                .extracting(OutboxEvents.Saved::payload)
                .containsOnly(json("""
                        {"bikeNo":"001-000001","reasonType":"LTE_FAULT","action":"CLEAR","setSeq":2,
                         "occurredAt":"2026-12-24T09:05:00+09:00"}
                        """));
    }

    @Test
    @DisplayName("F-RNT-20, D-RNT-118 반영되지 않은 해제 뒤에 다시 지정했으면 앞의 해제는 다시 보내지 않고 경보도 새 지정으로 한 번만 요청한다")
    void skipsReplacedClear() {
        request(OTHER_BIKE, "LTE_FAULT");
        applyBikeChange.execute(bike(BIKE, 2, "INSPECTION", reason("COMM_FAULT", null, 1, true)));
        clearLteFault(OTHER_BIKE, START.plusMinutes(5));
        transaction.executeWithoutResult(
                status -> inspections.requestIfAbsent(OTHER_BIKE, "LTE_FAULT", START.plusMinutes(20)));
        fixture.jdbc().sql("DELETE FROM outbox_event").update();

        runAfter(Duration.ofMinutes(30), 1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10").getFirst().payload())
                .isEqualTo(json("""
                        {"bikeNo":"001-000002","reasonType":"LTE_FAULT","action":"SET","setSeq":3,
                         "occurredAt":"2026-12-24T09:20:00+09:00"}
                        """));

        runAfter(Duration.ofMinutes(79), 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01")).isEmpty();
        runAfter(Duration.ofMinutes(80), 3);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01")).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-RNT-20 다시 보내기가 기다리는 사이 bike가 반영하거나 새로 해제하면 옛 지정을 다시 보내지 않는다")
    void rechecksBeforeSending(boolean isApplied) {
        request(OTHER_BIKE, "LTE_FAULT");
        fixture.jdbc().sql("DELETE FROM outbox_event").update();
        fixture.jdbc()
                .sql("UPDATE usage_restriction SET applied_seq = 1, next_send_at = NULL WHERE bike_no = ?")
                .param(BIKE)
                .update();
        clock.moveTo(START.plusMinutes(10).toZonedDateTime());

        resendWhileLocked(
                () -> {
                    if (isApplied) {
                        applyBikeChange.execute(
                                bike(OTHER_BIKE, 2, "DEVICE_CHECK", reason("LTE_FAULT", null, 1, true)));
                    } else {
                        clearLteFault(OTHER_BIKE, START.plusMinutes(10));
                    }
                },
                () -> {});

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .extracting(event -> event.payload().get("action").asString())
                .isEqualTo(isApplied ? List.of() : List.of("CLEAR"));
    }

    @Test
    @DisplayName("F-RNT-20, D-RNT-118 보낼 것을 고른 뒤에 다시 지정되면 앞의 해제는 다시 보내지 않고 경보도 요청하지 않는다")
    void rechecksReplacedClear() {
        request(OTHER_BIKE, "LTE_FAULT");
        clearLteFault(OTHER_BIKE, START.plusMinutes(5));
        fixture.jdbc().sql("DELETE FROM outbox_event").update();
        OffsetDateTime now = START.plusMinutes(65);
        clock.moveTo(now.toZonedDateTime());

        // 먼저 보낼 BIKE의 지정을 잠가, 앞의 해제까지 고른 뒤 보내기 전에 멈추게 한다
        resendWhileLocked(
                () -> fixture.row("SELECT * FROM usage_restriction WHERE bike_no = '%s' FOR UPDATE".formatted(BIKE)),
                () -> inspections.requestIfAbsent(OTHER_BIKE, "LTE_FAULT", now));

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .extracting(event -> event.messageKey() + " "
                        + event.payload().get("action").asString() + " "
                        + event.payload().get("setSeq").asLong())
                .containsExactlyInAnyOrder(BIKE + " SET 1", OTHER_BIKE + " SET 3");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01"))
                .extracting(event -> event.payload().get("businessId").asString())
                .containsExactly(BIKE);
        assertThat(fixture.row("SELECT * FROM usage_restriction WHERE clear_seq = 2"))
                .containsEntry("ops_alerted_at", null);
    }

    @Test
    @DisplayName("F-RNT-20, D-RNT-118 요청한 지 1시간이 지나도 반영되지 않으면 ROOT에 한 번만 알리고 다시 보내기는 이어 간다")
    void alertsOnce() {
        runAfter(Duration.ofMinutes(55), 2);
        runAfter(Duration.ofHours(1).minusSeconds(1), 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01")).isEmpty();

        runAfter(Duration.ofHours(1), 3);
        runAfter(Duration.ofHours(1).plusMinutes(10), 4);

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.payload().get("alertType").asString()).isEqualTo("RNT_BIKE_APPLY_DELAY");
                    assertThat(event.payload().get("causeId").asString())
                            .isEqualTo("RNT_BIKE_APPLY_DELAY:001-000001:2026-12-24T09:00:00+09:00");
                    assertThat(event.payload().get("businessId").asString()).isEqualTo(BIKE);
                    assertThat(event.payload().get("params")).isEqualTo(json("""
                                    {"bikeNo":"001-000001","reasonType":"COMM_FAULT","setSeq":1,"tenantId":"001"}
                                    """));
                });
    }

    @Test
    @DisplayName("F-RNT-20 한 건을 보내지 못해도 나머지는 보내고, 실패한 것은 다음 회차에 다시 보낸다")
    void continuesAfterFailure() {
        request(OTHER_BIKE, "COMM_FAULT");
        doThrow(new IllegalStateException("시험"))
                .doCallRealMethod()
                .when(events)
                .requestAgain(argThat(due -> due != null && due.bikeNo().equals(BIKE)), any());

        clock.moveTo(START.plusMinutes(10).toZonedDateTime());
        assertThatThrownBy(() -> resendRestrictions.execute()).hasMessage("시험");
        runAfter(Duration.ofMinutes(11), 4);

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .extracting(OutboxEvents.Saved::messageKey)
                .containsExactly(BIKE, OTHER_BIKE, OTHER_BIKE, BIKE);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-20, D-RNT-140 두 pod가 함께 돌아도 다시 보내기와 운영 경보는 한 번이다")
    void sendsOnce() {
        clock.advance(Duration.ofHours(1));

        var outcomes = ConcurrentCalls.twice(() -> {
            resendRestrictions.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-20 1단계, D-RNT-242 통신 장애를 판정하지 못하면 자동 분실을 하지 않고, 다음 회차에 장애와 알림을 남긴다")
    void stopsWhenJudgementFails() {
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        WatchSetup.addFleet(fixture.jdbc(), 100, 30, START.minusHours(30));
        doThrow(new IllegalStateException("시험"))
                .doCallRealMethod()
                .when(notifications)
                .requestCommOutage(any(), any(), any(), any());

        assertThatThrownBy(() -> convertLostBikes.execute()).hasMessage("시험");
        assertThat(fixture.count("bike_usage WHERE lost_cause = 'AUTO'")).isZero();
        assertThat(fixture.count("comm_outage")).isZero();

        doCallRealMethod().when(notifications).requestCommOutage(any(), any(), any(), any());
        convertLostBikes.execute();
        assertThat(fixture.count("comm_outage")).isOne();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-07")).hasSize(1);
    }

    private void runAfter(Duration sinceRequest, int expectedTotal) {
        clock.moveTo(START.plus(sinceRequest).toZonedDateTime());
        resendRestrictions.execute();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(expectedTotal);
    }

    /** 다른 처리가 {@code lock}으로 행을 잠근 동안 다시 보내기가 그 행을 기다리게 하고, 그때 {@code change}를 하고 커밋한다. */
    private void resendWhileLocked(Runnable lock, Runnable change) {
        CountDownLatch isLocked = new CountDownLatch(1);
        var outcomes = ConcurrentCalls.together(
                () -> transaction.execute(status -> {
                    lock.run();
                    isLocked.countDown();
                    await().pollInSameThread()
                            .atMost(Duration.ofSeconds(5))
                            .until(() -> fixture.count(
                                            "pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))")
                                    > 0);
                    change.run();
                    return true;
                }),
                () -> {
                    isLocked.await();
                    resendRestrictions.execute();
                    return true;
                });
        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
    }

    private void clearLteFault(String bikeNo, OffsetDateTime now) {
        transaction.executeWithoutResult(status -> {
            long clearSeq = restrictions
                    .clearLteFaultIfActive(bikeNo, now, now.plusMinutes(10))
                    .orElseThrow();
            events.requestLteFaultClear(bikeNo, clearSeq, now);
        });
    }

    private void request(String bikeNo, String reasonType) {
        if (fixture.count("bike_copy WHERE bike_no = '%s'".formatted(bikeNo)) == 0) {
            applyBikeChange.execute(bike(bikeNo, 1, "ACTIVE"));
            FieldSetup.place(fixture.jdbc(), bikeNo, "UNRECOVERED", null);
        }
        transaction.executeWithoutResult(status -> inspections.requestIfAbsent(bikeNo, reasonType, START));
    }
}
