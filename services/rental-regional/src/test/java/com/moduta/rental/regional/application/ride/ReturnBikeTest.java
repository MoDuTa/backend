package com.moduta.rental.regional.application.ride;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.ride.RideScenario.BEACON;
import static com.moduta.rental.regional.application.ride.RideScenario.RETURN_STATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.anomaly.ConfirmPendingFee;
import com.moduta.rental.regional.application.anomaly.dto.ConfirmPendingFeeCommand;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.ReceiveStatusReport;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** F-RNT-03. 과금 단위 5분, 단가 200원, 유예 5분, 도난 기준 4시간이다. */
@RentTest
class ReturnBikeTest {

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ConfirmPendingFee confirmPendingFee;

    @Autowired
    StationPort stations;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;
    String id;

    @BeforeEach
    void ride() {
        device = rents.prepare();
        id = rides.ride(device);
    }

    // ---- 기본 흐름

    @Test
    @DisplayName("F-RNT-03 4·5단계 반납할 수 있는 대여소에서 잠그면 대여 종료, 자전거 대기, 요금, 이벤트, 알림을 함께 남긴다")
    void returnsBike() {
        clock.advance(Duration.ofMinutes(30));

        assertThat(rides.send(device, rides.locked(2, id)).getAckSeq()).isEqualTo(2);

        assertEnded("RETURNED", START.plusMinutes(30), 1);
        assertThat(rides.rental(id))
                .containsEntry("return_station_id", RETURN_STATION)
                .containsEntry("is_late_return", false)
                .containsEntry("is_fee_pending", false);
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", RETURN_STATION)
                .containsEntry("rental_id", null);
        assertThat(stock(RETURN_STATION)).isEqualTo(1);
        assertThat(fees()).containsExactly("1:0:RETURNED");
        assertThat(rides.lockResults()).containsExactly("RETURNED");
        assertThat(rides.handlings()).containsExactly("LOCK_RESULT:APPLIED");
        assertThat(rides.anomalies()).isEmpty();

        JsonNode fee = only("EV-RNT-02");
        assertThat(fee.get("rentalId").asString()).isEqualTo(id);
        assertThat(fee.get("feeRevision").asInt()).isEqualTo(1);
        JsonNode ended = only("EV-RNT-03");
        assertThat(ended.get("rentalId").asString()).isEqualTo(id);
        assertThat(ended.get("userId").asString()).isEqualTo(USER);
        assertThat(ended.get("bikeNo").asString()).isEqualTo(BIKE);
        assertThat(ended.get("rentStationId").asString()).isEqualTo(STATION);
        assertThat(ended.get("returnStationId").asString()).isEqualTo(RETURN_STATION);
        assertThat(ended.get("endReason").asString()).isEqualTo("RETURNED");
        assertThat(ended.get("endedAt").asString()).isEqualTo("2026-12-24T09:30:00+09:00");
        assertThat(ended.get("isLateReturn").asBoolean()).isFalse();
        assertThat(ended.get("isCorrection").asBoolean()).isFalse();
        JsonNode released = only("EV-RNT-11");
        assertThat(released.get("releaseReason").asString()).isEqualTo("RENTAL_ENDED");
        assertThat(released.get("feeAmount").asInt()).isZero();
        assertThat(released.get("slotSeq").asInt()).isZero();
        assertThat(rides.payloads("EV-RNT-05")).hasSize(1);

        JsonNode notice = only("EV-RNT-07");
        assertThat(notice.get("alertType").asString()).isEqualTo("RETURN_DONE");
        assertThat(notice.get("targetUserId").asString()).isEqualTo(USER);
        assertThat(notice.get("causeId").asString()).isEqualTo(id + ":RETURN_DONE:1");
        assertThat(notice.get("params").get("returnStationId").asString()).isEqualTo(RETURN_STATION);
        assertThat(notice.get("params").get("endedAt").asString()).isEqualTo("2026-12-24T09:30:00+09:00");
        assertThat(notice.get("params").get("feeAmount").asInt()).isZero();
        assertThat(notice.get("params").get("lockReceivedAt").asString()).isEqualTo("2026-12-24T09:30:00+09:00");
    }

    @ParameterizedTest
    @CsvSource({"65,0,false", "80,800,true", "300,9600,true"})
    @DisplayName("R-RNT-10 예정 시각을 넘겨 반납하면 유예 안은 0원, 넘으면 예정 시각부터 도난 전환 예정 시각까지만 센다")
    void chargesOverTime(int minutes, int fee, boolean isLate) {
        fixture.jdbc().sql("UPDATE rental SET status = 'OVERDUE'").update();
        clock.advance(Duration.ofMinutes(minutes));

        rides.send(device, rides.locked(2, id));

        assertThat(fees()).containsExactly("1:%d:RETURNED".formatted(fee));
        assertThat(rides.rental(id)).containsEntry("is_late_return", isLate);
        assertThat(only("EV-RNT-07").get("params").get("feeAmount").asInt()).isEqualTo(fee);
    }

    @Test
    @DisplayName("R-RNT-06 LTE가 늦게 와도 종료 시각은 받은 시각이 아니라 잠근 시각이다")
    void endsWhenLocked() {
        clock.advance(Duration.ofMinutes(50));
        TestEvent locked = rides.locked(2, id);
        clock.advance(Duration.ofMinutes(40));

        rides.send(device, locked);

        assertEnded("RETURNED", START.plusMinutes(50), 1);
        assertThat(fees()).containsExactly("1:0:RETURNED");
        assertThat(rides.anomalies()).isEmpty();
    }

    @Test
    @DisplayName("R-RNT-06, D-RNT-226 기준점이 없는 잠금이면 앞선 사건의 시각으로 끝내고, 실제와 과금 단위보다 다를 수 있으면 이상 건을 남긴다")
    void estimatesLockTime() {
        clock.advance(Duration.ofMinutes(90));
        TestEvent locked = rides.locked(2, id).with("bootNo", BOOT + 1);

        receiveDeviceEvents.execute(device.eventReport(BOOT + 2, 1_000, locked));

        assertEnded("RETURNED", START, 1);
        assertThat(rides.anomalies()).containsExactly("TIME_GAP");
    }

    @ParameterizedTest
    @CsvSource({"5,true,0", "6,true,1", "0,false,1"})
    @DisplayName("D-RNT-226 추정한 시각과 받은 시각의 차이가 과금 단위 안이면 이상 건을 남기지 않고, 요금 항목이 없으면 늘 남긴다")
    void leavesTimeGapOverUnit(int minutes, boolean hasFeeItems, int count) {
        if (!hasFeeItems) {
            removeFeeItems();
        }
        clock.advance(Duration.ofMinutes(minutes));

        receiveDeviceEvents.execute(
                device.eventReport(BOOT + 2, 1_000, rides.locked(2, id).with("bootNo", BOOT + 1)));

        assertThat(rides.rental(id)).containsEntry("status", "ENDED");
        assertThat(rides.anomalies())
                .filteredOn(type -> type.equals("TIME_GAP"))
                .hasSize(count);
    }

    @Test
    @DisplayName("S3 E1 고정한 요금 항목이 없으면 대여는 끝내고 요금 확정만 미룬다")
    void postponesFee() {
        removeFeeItems();

        rides.send(device, rides.locked(2, id));

        assertThat(rides.rental(id))
                .containsEntry("status", "ENDED")
                .containsEntry("fee_revision", 0)
                .containsEntry("is_fee_pending", true);
        assertThat(fees()).isEmpty();
        assertThat(rides.payloads("EV-RNT-02")).isEmpty();
        assertThat(rides.anomalies()).containsExactly("NO_FEE_ITEMS");
        assertThat(only("EV-RNT-11").get("feeAmount").isNull()).isTrue();
        JsonNode notice = only("EV-RNT-07");
        assertThat(notice.get("causeId").asString()).isEqualTo(id + ":RETURN_DONE:0");
        assertThat(notice.get("params").get("feeAmount").isNull()).isTrue();
    }

    @Test
    @DisplayName("S3 점검을 지정한 자전거면 반납은 받되 대여 가능 대수에 더하지 않는다")
    void keepsRestrictedBikeOutOfStock() {
        fixture.restrict(BIKE, "POST_RIDE_CHECK", null, 1);

        rides.send(device, rides.locked(2, id));

        assertThat(rides.usage()).containsEntry("usage_status", "IDLE");
        assertThat(rides.payloads("EV-RNT-05")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-03 4단계 같은 잠금이 다시 와도 한 번만 판정한다")
    void judgesOnce() {
        TestEvent locked = rides.locked(2, id);
        rides.send(device, locked);
        clock.advance(Duration.ofMinutes(5));

        rides.send(device, locked);

        assertThat(rides.lockResults()).containsExactly("RETURNED");
        assertThat(fees()).hasSize(1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertThat(rides.alerts()).containsExactly("RETURN_DONE");
    }

    // ---- 반납 불가

    @Test
    @DisplayName("F-RNT-03 A1 반납할 수 없으면 임시잠금으로 바꾸고 대여는 그대로 두며, 다시 잠가도 알린다")
    void locksTemporarily() {
        rides.send(device, rides.lockedElsewhere(2, id).withContent("isSessionDiscarded", true));

        assertThat(rides.rental(id)).containsEntry("status", "RIDING").containsEntry("ended_at", null);
        assertThat(rides.usage())
                .containsEntry("usage_status", "TEMP_LOCKED")
                .containsEntry("rental_id", id)
                .containsEntry("state_event_seq", 2L);
        assertThat(fees()).isEmpty();
        JsonNode notice = only("EV-RNT-07");
        assertThat(notice.get("alertType").asString()).isEqualTo("RETURN_DENIED");
        assertThat(notice.get("params").get("denyReason").asString()).isEqualTo("NO_BEACON");
        assertThat(notice.get("params").get("isSessionDiscarded").asBoolean()).isTrue();
        verify(stations, never()).getSnapshots(any());

        rides.send(device, rides.lockedElsewhere(3, id));

        assertThat(rides.usage()).containsEntry("usage_status", "TEMP_LOCKED").containsEntry("state_event_seq", 3L);
        assertThat(rides.alerts()).containsExactly("RETURN_DENIED", "RETURN_DENIED");
        assertThat(rides.lockResults()).containsExactly("TEMP_LOCKED:NO_BEACON", "TEMP_LOCKED:NO_BEACON");
    }

    @Test
    @DisplayName("F-RNT-03 A1 임시잠금한 채로 반납할 수 있는 대여소에서 다시 잠그면 반납이다")
    void returnsAfterDenial() {
        rides.send(device, rides.lockedElsewhere(2, id));
        clock.advance(Duration.ofMinutes(10));

        rides.send(device, rides.unlocked(3, id), rides.locked(4, id));

        assertEnded("RETURNED", START.plusMinutes(10), 1);
        assertThat(rides.lockResults()).containsExactly("TEMP_LOCKED:NO_BEACON", "RETURNED");
    }

    @Test
    @DisplayName("F-RNT-03 E2, A1-3 설치되지 않은 비콘이면 이상 건을 남기고 그 비콘의 대여소를 station에 묻는다")
    void rejectsUnknownBeacon() {
        rides.placeReturnStation(2, "OPERATING");

        rides.send(device, rides.locked(2, id));

        assertThat(rides.lockResults()).containsExactly("TEMP_LOCKED:BEACON_UNKNOWN");
        assertThat(rides.anomalies()).containsExactly("BEACON_NOT_INSTALLED");
        verify(stations, timeout(5_000)).findByBeacon(BEACON);
    }

    @Test
    @DisplayName("F-RNT-03 A1-3 운영하지 않는 대여소면 반납 불가로 하고 그 대여소의 사본을 맞춘다")
    void rejectsClosedStation() {
        rides.placeReturnStation(2, "PAUSED", BEACON);

        rides.send(device, rides.locked(2, id));

        assertThat(rides.lockResults()).containsExactly("TEMP_LOCKED:STATION_CLOSED");
        assertThat(rides.anomalies()).isEmpty();
        verify(stations, timeout(5_000)).getSnapshots(List.of(RETURN_STATION));
    }

    @Test
    @DisplayName("F-RNT-03 E3 가운데 위치가 대여소에서 100m 넘게 떨어지면 반납 불가와 이상 건이다")
    void rejectsFarPosition() {
        rides.send(device, rides.locked(2, id).withContent("gps", RideScenario.gps(3, 37.5685, 8.5)));

        assertThat(rides.lockResults()).containsExactly("TEMP_LOCKED:GPS_TOO_FAR");
        assertThat(rides.anomalies()).containsExactly("GPS_TOO_FAR");
        assertThat(only("EV-RNT-07").get("params").get("denyReason").asString()).isEqualTo("GPS_TOO_FAR");
    }

    @Test
    @DisplayName("F-RNT-03 E6 쓸 수 있는 위치가 3개보다 적으면 GPS 없이 판정해 반납하고 이상 건만 남긴다")
    void returnsWithoutGps() {
        rides.send(device, rides.locked(2, id).withContent("gps", RideScenario.gps(5, 37.9, 60)));

        assertThat(rides.lockResults()).containsExactly("RETURNED");
        assertThat(rides.anomalies()).containsExactly("GPS_SHORT");
        assertThat(rides.alerts()).containsExactly("RETURN_DONE");
    }

    @Test
    @DisplayName("F-RNT-03 E1 레버가 덜 잠겼으면 판정하지 않고 잠금 미완료만 알리며, 끝난 대여면 기록만 한다")
    void waitsForLever() {
        rides.send(device, rides.locked(2, id).withContent("isLeverLocked", false));

        assertThat(rides.usage()).containsEntry("usage_status", "RIDING");
        assertThat(rides.lockResults()).isEmpty();
        assertThat(only("EV-RNT-07").get("alertType").asString()).isEqualTo("LOCK_INCOMPLETE");

        rides.send(device, rides.locked(3, id));
        rides.clearEvents();
        rides.send(device, rides.locked(4, id).withContent("isLeverLocked", false));

        assertThat(rides.alerts()).isEmpty();
        assertThat(rides.anomalies()).isEmpty();
    }

    @Test
    @DisplayName("부록 B.1 뒤 사건을 먼저 처리했으면 늦게 온 앞 잠금은 이용 상태를 되돌리지 않는다")
    void ignoresStaleLock() {
        TestEvent locked = rides.locked(2, id);
        clock.advance(Duration.ofMinutes(1));
        rides.send(device, rides.unlocked(3, id));

        rides.send(device, locked);

        assertThat(rides.usage()).containsEntry("usage_status", "RIDING").containsEntry("state_event_seq", 3L);
        assertThat(rides.rental(id)).containsEntry("status", "RIDING");
        assertThat(rides.handlings()).containsExactly("LOCK_RESULT:STALE", "TEMP_UNLOCK:APPLIED");
        assertThat(rides.lockResults()).containsExactly("RECORDED");
        assertThat(rides.alerts()).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-03 E1, 부록 B.1 완전히 잠근 사건을 먼저 처리했으면 늦게 온 덜 잠긴 잠금은 알리지 않는다")
    void ignoresStaleIncompleteLock() {
        TestEvent loose = rides.locked(2, id).withContent("isLeverLocked", false);
        rides.send(device, rides.lockedElsewhere(3, id));

        rides.send(device, loose);

        assertThat(rides.alerts()).containsExactly("RETURN_DENIED");
        assertThat(rides.handlings()).containsExactly("LOCK_RESULT:STALE", "LOCK_RESULT:APPLIED");
    }

    @Test
    @DisplayName("부록 B.1 단말이 바뀌었으면 순번과 상관없이 지금 달린 단말의 사건을 뒤로 본다")
    void ordersByCurrentDevice() {
        rides.send(device, rides.lockedElsewhere(5, id));
        TestDevice replaced = TestDevice.on(BIKE);
        applyBikeChange.execute(replaced.assetReplacing(device, START.plusDays(1), 2));
        issueRequestTo(replaced);

        rides.send(replaced, rides.unlocked(1, id));
        assertThat(rides.usage()).containsEntry("usage_status", "RIDING").containsEntry("state_event_seq", 1L);

        issueRequestTo(device);
        rides.send(device, rides.lockedElsewhere(6, id));
        assertThat(rides.usage()).containsEntry("usage_status", "RIDING").containsEntry("state_event_seq", 1L);
    }

    @Test
    @DisplayName("S2 E3, 부록 B.3 단말 기록을 지운 뒤 같은 잠금이 다시 와도 판정이 남아 있으면 다시 판정하지 않는다")
    void keepsJudgementAfterCleanup() {
        // 순번 2가 비어 확인 순번이 올라가지 않는다
        TestEvent locked = rides.locked(3, id);
        rides.send(device, locked);
        fixture.jdbc().sql("DELETE FROM device_event WHERE event_seq = 3").update();

        rides.send(device, locked);

        assertThat(rides.lockResults()).containsExactly("RETURNED");
        assertThat(rides.anomalies()).isEmpty();
        assertThat(rides.alerts()).containsExactly("RETURN_DONE");

        // 빈 곳이 채워지면 판정만 남은 순번까지 확인해 단말이 기록을 지운다
        TestEvent missing = TestEvent.lockWithoutRental(2, BOOT, rents.elapsed());
        assertThat(rides.send(device, missing, locked).getAckSeq()).isEqualTo(3);
        assertThat(rides.lockResults()).containsExactly("RETURNED");
    }

    @Test
    @DisplayName("S3 E1, F-RNT-15 요금 확정을 미룬 대여는 MASTER가 정책 버전을 지정하면 잠근 시각까지의 첫 요금을 확정한다")
    void confirmsPostponedFee() {
        removeFeeItems();
        clock.advance(Duration.ofMinutes(120));
        rides.send(device, rides.locked(2, id));
        rides.clearEvents();
        clock.advance(Duration.ofMinutes(30));

        confirmPendingFee.execute(ConfirmPendingFeeCommand.builder()
                .anomalyId(fixture.texts("SELECT anomaly_id FROM anomaly").getFirst())
                .adminId("A-1")
                .isCentralMaster(false)
                .policyVersion("P1")
                .build());

        assertEnded("RETURNED", START.plusMinutes(120), 1);
        assertThat(fees()).containsExactly("1:2400:RETURNED");
        assertThat(only("EV-RNT-02").get("amount").asInt()).isEqualTo(2_400);
        assertThat(rides.payloads("EV-RNT-03")).isEmpty();
    }

    // ---- 도난 전환 뒤 반납

    @Test
    @DisplayName("F-RNT-03 A3-1 도난 전환 전에 잠갔으면 반납으로 바꾸고 요금을 줄이며 그 대여의 도난 점검만 푼다")
    void correctsTheft() {
        clock.advance(Duration.ofHours(4));
        TestEvent locked = rides.locked(2, id);
        clock.advance(Duration.ofHours(2));
        rides.convertToTheft(id, START.plusHours(5), 9_600);

        rides.send(device, locked);

        assertEnded("RETURNED", START.plusHours(4), 2);
        assertThat(rides.rental(id))
                .containsEntry("return_station_id", RETURN_STATION)
                .extractingByKey("theft_converted_at")
                .isNotNull();
        assertThat(fees()).containsExactly("1:9600:THEFT_CONVERTED", "2:7200:RETURNED");
        assertThat(only("EV-RNT-02").get("feeRevision").asInt()).isEqualTo(2);
        JsonNode ended = only("EV-RNT-03");
        assertThat(ended.get("isCorrection").asBoolean()).isTrue();
        assertThat(ended.get("endReason").asString()).isEqualTo("RETURNED");
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("unrecovered_reason", null)
                .containsEntry("current_station_id", RETURN_STATION);
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "CLEARED");
        JsonNode clear = only("EV-RNT-10");
        assertThat(clear.get("basisId").asString()).isEqualTo(id);
        assertThat(stock(RETURN_STATION)).isEqualTo(1);
        // 이미 도난 전환을 알렸고 중앙의 자리도 그때 비웠다
        assertThat(rides.payloads("EV-RNT-11")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"UNRECOVERED,1", "POST_RIDE_CHECK,0"})
    @DisplayName("R-RNT-14, D-RNT-70 이미 발견돼 대기인 자전거의 마지막 점검 지정이 풀려 빌릴 수 있게 되면 지금 대여소의 재고를 늘린다")
    void restocksFoundBike(String otherReason, int added) {
        TestEvent locked = rides.locked(2, id);
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, START.plusHours(5), 9_600);
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'IDLE', unrecovered_reason = NULL, current_station_id = ?")
                .param(STATION)
                .update();
        if (!otherReason.equals("UNRECOVERED")) {
            fixture.restrict(BIKE, otherReason, null, 1);
        }
        int before = stock(STATION);

        rides.send(device, locked);

        assertEnded("RETURNED", START, 2);
        assertThat(rides.usage()).containsEntry("usage_status", "IDLE").containsEntry("current_station_id", STATION);
        assertThat(stock(STATION)).isEqualTo(before + added);
        assertThat(rides.payloads("EV-RNT-05"))
                .extracting(changed -> changed.get("stationId").asString())
                .containsExactlyElementsOf(Collections.nCopies(added, STATION));
    }

    @Test
    @DisplayName("F-RNT-09 A1, F-RNT-03 A3-1 도난 전환된 자전거를 자동 발견한 뒤에 전환 전의 잠금 기록이 늦게 와도 대여를 정정하고 재고는 한 번만 늘린다")
    void correctsTheftAfterAutoFound() {
        clock.advance(Duration.ofHours(4));
        TestEvent locked = rides.locked(2, id);
        clock.advance(Duration.ofHours(2));
        rides.convertToTheft(id, START.plusHours(5), 9_600);

        reportLockedAtBeacon();
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", RETURN_STATION);
        assertThat(rides.anomalies()).containsExactly("AUTO_FOUND");
        assertThat(rides.payloads("EV-RNT-05")).isEmpty();

        rides.send(device, locked);

        assertEnded("RETURNED", START.plusHours(4), 2);
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", RETURN_STATION);
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "CLEARED");
        assertThat(stock(RETURN_STATION)).isEqualTo(1);
        assertThat(rides.payloads("EV-RNT-05")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-09 A1 도난 전환된 대여의 잠금 결과를 함께 담은 상태 보고면 반납으로 처리하고 자동 발견으로 남기지 않는다")
    void prefersLockResultToAutoFound() {
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, START.plusHours(5), 9_600);

        reportLockedAtBeacon(rides.locked(2, id));

        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", RETURN_STATION);
        assertThat(rides.anomalies()).isEmpty();
        assertThat(fixture.count("bike_usage_history WHERE cause_type = 'AUTO_FOUND'"))
                .isZero();
    }

    private void reportLockedAtBeacon(TestEvent... events) {
        Map<String, Object> body = device.statusBody(BOOT, rents.elapsed(), "LOCKED", events);
        body.put(
                "beacon",
                Map.of(
                        "tenantId",
                        "001",
                        "beaconId",
                        BEACON,
                        "rssi",
                        -55,
                        "bootNo",
                        BOOT,
                        "elapsedMs",
                        rents.elapsed()));
        receiveStatusReport.execute(device.message(body, events));
    }

    @Test
    @DisplayName("F-RNT-03 A3-2, D-RNT-84 도난 전환 뒤에 잠갔으면 요금과 점검은 두고 자전거만 대기로 바꾼다")
    void findsStolenBike() {
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, START.plusHours(5), 9_600);

        rides.send(device, rides.locked(2, id));

        assertEnded("THEFT_CONVERTED", START.plusHours(5), 1);
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", RETURN_STATION);
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(rides.payloads("EV-RNT-02")).isEmpty();
        assertThat(rides.payloads("EV-RNT-03")).isEmpty();
        assertThat(rides.payloads("EV-RNT-05")).isEmpty();
        assertThat(rides.anomalies()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {240, 360})
    @DisplayName("F-RNT-03 A3·E6 도난 전환 뒤 반납도 위치를 확인하지 못했으면 GPS 부족 이상 건을 남긴다")
    void leavesGpsShortAfterTheft(int lockedAfterMinutes) {
        clock.advance(Duration.ofMinutes(lockedAfterMinutes));
        TestEvent locked = rides.locked(2, id).withContent("gps", List.of());
        rides.convertToTheft(id, START.plusHours(5), 9_600);

        rides.send(device, locked);

        assertThat(rides.usage()).containsEntry("usage_status", "IDLE");
        assertThat(rides.anomalies()).containsExactly("GPS_SHORT");
    }

    @Test
    @DisplayName("S4 4단계, D-RNT-228 도난 뒤 반납한 자전거가 장기 미회수였으면 표시를 풀고 알린다")
    void clearsLongUnrecovered() {
        clock.advance(Duration.ofDays(40));
        rides.convertToTheft(id, START.plusHours(5), 9_600);
        fixture.jdbc()
                .sql("UPDATE bike_usage SET is_long_unrecovered = true, long_change_seq = 1")
                .update();

        rides.send(device, rides.locked(2, id));

        assertThat(rides.usage()).containsEntry("usage_status", "IDLE").containsEntry("is_long_unrecovered", false);
        JsonNode changed = only("EV-RNT-04");
        assertThat(changed.get("bikeNo").asString()).isEqualTo(BIKE);
        assertThat(changed.get("isLongUnrecovered").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("D-RNT-184 회원 번호를 지운 대여면 도난 전환을 정정해도 대여 종료를 다시 보내지 않는다")
    void correctsWithoutUser() {
        TestEvent locked = rides.locked(2, id);
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, START.plusHours(5), 9_600);
        fixture.jdbc().sql("UPDATE rental SET user_id = NULL").update();

        rides.send(device, locked);

        assertEnded("RETURNED", START, 2);
        assertThat(rides.payloads("EV-RNT-03")).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-228 도난 전환 뒤 그 자전거로 다른 대여를 시작했으면 정정만 하고 자전거는 건드리지 않는다")
    void keepsBikeOfLaterRental() {
        TestEvent locked = rides.locked(2, id);
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, START.plusHours(5), 9_600);
        fixture.addRental("001-R9", BIKE, device.publicKey(), "U9", "RIDING");
        fixture.jdbc()
                .sql("UPDATE rental SET started_at = ?, due_at = ? WHERE rental_id = '001-R9'")
                .params(START.plusHours(6), START.plusHours(7))
                .update();
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'RIDING', unrecovered_reason = NULL, rental_id = '001-R9'")
                .update();

        rides.send(device, locked);

        assertEnded("RETURNED", START, 2);
        assertThat(rides.usage()).containsEntry("usage_status", "RIDING").containsEntry("rental_id", "001-R9");
    }

    @Test
    @DisplayName("F-RNT-03 E4 도난 전환 뒤인데 반납할 수 없는 잠금이면 이상 건만 남긴다")
    void leavesUnreturnableAfterTheft() {
        TestEvent locked = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, START.plusHours(5), 9_600);

        rides.send(device, locked);

        assertEnded("THEFT_CONVERTED", START.plusHours(5), 1);
        assertThat(rides.usage()).containsEntry("usage_status", "UNRECOVERED");
        assertThat(rides.anomalies()).containsExactly("LOCK_AFTER_END");
        assertThat(rides.alerts()).isEmpty();
    }

    // ---- 끝난 대여의 잠금

    @Test
    @DisplayName("F-RNT-03 E4 반납으로 끝난 대여를 또 잠그면 이상 건을 남기고, 반납한 잠금보다 앞선 것이면 기록만 한다")
    void leavesLockAfterReturn() {
        TestEvent earlier = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofMinutes(10));
        rides.send(device, rides.locked(4, id));

        rides.send(device, earlier);
        assertThat(rides.anomalies()).isEmpty();

        clock.advance(Duration.ofMinutes(10));
        rides.send(device, rides.locked(5, id));

        assertEnded("RETURNED", START.plusMinutes(10), 1);
        assertThat(rides.anomalies()).containsExactly("LOCK_AFTER_END");
        assertThat(rides.handlings())
                .containsExactly("LOCK_RESULT:STALE", "LOCK_RESULT:APPLIED", "LOCK_RESULT:RECORDED");
        assertThat(rides.alerts()).containsExactly("RETURN_DONE");
    }

    @Test
    @DisplayName("F-RNT-03 A4-2 관리자 반납 보정 뒤에 온 더 이른 마지막 잠금이면 종료 시각만 앞당기고 요금을 줄인다")
    void movesAdminReturnEarlier() {
        clock.advance(Duration.ofMinutes(70));
        // 비콘이 없어 반납할 수 없는 잠금이어도 마지막 잠금이면 쓴다
        TestEvent locked = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofMinutes(50));
        rides.endByAdmin(id, START.plusMinutes(120), 2_400);

        rides.send(device, locked);

        assertEnded("ADMIN_RETURN", START.plusMinutes(70), 2);
        assertThat(rides.rental(id)).containsEntry("return_station_id", STATION);
        assertThat(fees()).containsExactly("1:2400:ADMIN_RETURN", "2:400:ADMIN_RETURN");
        assertThat(rides.usage()).containsEntry("usage_status", "IDLE").containsEntry("current_station_id", STATION);
        assertThat(rides.anomalies()).isEmpty();
        assertThat(rides.payloads("EV-RNT-03")).isEmpty();
        assertThat(rides.handlings()).containsExactly("LOCK_RESULT:APPLIED");
    }

    @Test
    @DisplayName("F-RNT-03 A4-1 잠금 뒤에 풀린 기록이 함께 왔으면 종료 시각을 앞당기지 않고 이상 건을 남긴다")
    void keepsAdminReturnWhenUnlockedAfter() {
        TestEvent locked = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofMinutes(10));
        TestEvent unlocked = rides.unlocked(3, id);
        clock.advance(Duration.ofMinutes(110));
        rides.endByAdmin(id, START.plusMinutes(120), 2_400);

        rides.send(device, locked, unlocked);

        assertEnded("ADMIN_RETURN", START.plusMinutes(120), 1);
        assertThat(rides.anomalies()).containsExactly("LOCK_AFTER_END");
    }

    @Test
    @DisplayName("F-RNT-03 A4-3 종료 시각보다 늦은 잠금이나 보존 기간이 지난 대여의 잠금이면 이상 건만 남긴다")
    void keepsAdminReturn() {
        TestEvent early = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofMinutes(30));
        rides.endByAdmin(id, START.plusMinutes(20), 0);
        rides.send(device, rides.lockedElsewhere(3, id));

        clock.advance(Duration.ofDays(91));
        rides.send(device, early);

        assertEnded("ADMIN_RETURN", START.plusMinutes(20), 1);
        assertThat(rides.anomalies()).containsExactly("LOCK_AFTER_END", "LOCK_AFTER_END");
    }

    @Test
    @DisplayName("F-RNT-03 A4-1, D-RNT-226 추정한 시각이어도 종료 시각을 앞당기고 이상 건을 함께 남긴다")
    void movesAdminReturnToEstimatedTime() {
        TestEvent locked = rides.lockedElsewhere(2, id).with("bootNo", BOOT + 1);
        clock.advance(Duration.ofMinutes(120));
        rides.endByAdmin(id, START.plusMinutes(120), 2_400);

        receiveDeviceEvents.execute(device.eventReport(BOOT + 2, 1_000, locked));

        assertEnded("ADMIN_RETURN", START, 2);
        assertThat(rides.anomalies()).containsExactly("TIME_GAP");
    }

    @Test
    @DisplayName("F-RNT-03 A4-1, 부록 B.3 90일이 지났어도 처리 전 신고가 있으면 기록이 남아 있으므로 종료 시각을 앞당긴다")
    void movesAdminReturnWhileReported() {
        TestEvent locked = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofDays(91));
        rides.endByAdmin(id, START.plusMinutes(120), 2_400);
        fixture.jdbc().sql("""
                        INSERT INTO user_report
                            (report_id, report_type, target_type, target_id, user_id, reported_at, content, latitude,
                             longitude)
                        VALUES ('001-P1', 'RETURN_FAIL', 'RENTAL', ?, ?, ?, '반납이 안 돼요', 37.5, 127.0)
                        """).params(id, USER, START.plusDays(1)).update();

        rides.send(device, locked);

        assertEnded("ADMIN_RETURN", START, 2);
    }

    @Test
    @DisplayName("F-RNT-03 A4-4 요금을 줄인 뒤 풀린 기록이나 같은 잠금이 와도 되돌리지 않고, 풀린 기록은 이상 건만 남긴다")
    void keepsReducedFee() {
        TestEvent locked = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofMinutes(130));
        TestEvent unlocked = rides.unlocked(3, id);
        rides.endByAdmin(id, START.plusMinutes(120), 2_400);
        rides.send(device, locked);
        assertEnded("ADMIN_RETURN", START, 2);

        rides.send(device, locked, unlocked);

        assertEnded("ADMIN_RETURN", START, 2);
        assertThat(rides.anomalies()).containsExactly("UNLOCK_AFTER_END");
    }

    @Test
    @DisplayName("F-RNT-03 A4-1 함께 온 해제 실행을 열린 것으로 봤으면 그 앞의 잠금으로 종료 시각을 앞당기지 않는다")
    void keepsAdminReturnWhenOpenedByExecution() {
        String unlockId = "001-T1";
        fixture.jdbc()
                .sql("""
                        INSERT INTO temp_unlock_request
                            (unlock_request_id, rental_id, reason, status, issued_at, attempt_deadline_at,
                             session_key_enc)
                        VALUES (?, ?, 'NO_SESSION', 'PENDING_UNLOCK', ?, ?, ?)
                        """)
                .params(unlockId, id, START, START.plusMinutes(1), new byte[] {1})
                .update();
        TestEvent locked = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofMinutes(10));
        TestEvent executed = TestEvent.of(3, "UNLOCK_EXEC", id, unlockId, BOOT, rents.elapsed())
                .withContent("purpose", "TEMP_UNLOCK");
        clock.advance(Duration.ofMinutes(110));
        rides.endByAdmin(id, START.plusMinutes(120), 2_400);
        Map<String, Object> body = device.statusBody(BOOT, rents.elapsed(), "OPEN", locked, executed);
        body.put("unlockRecords", List.of(Map.of("requestId", unlockId, "isExecuted", true, "result", "NONE")));

        receiveStatusReport.execute(device.message(body, locked, executed));

        assertEnded("ADMIN_RETURN", START.plusMinutes(120), 1);
        assertThat(rides.anomalies()).contains("LOCK_AFTER_END");
    }

    @Test
    @DisplayName("F-RNT-03 A4-2 요금이 미확정이면 종료 시각만 바꾸고 요금은 첫 확정에 맡긴다")
    void movesPendingAdminReturn() {
        TestEvent locked = rides.lockedElsewhere(2, id);
        clock.advance(Duration.ofMinutes(120));
        rides.endByAdmin(id, START.plusMinutes(120), 0);
        fixture.jdbc().sql("DELETE FROM rental_fee").update();
        removeFeeItems();
        fixture.jdbc()
                .sql("UPDATE rental SET fee_revision = 0, is_fee_pending = true")
                .update();

        rides.send(device, locked);

        assertEnded("ADMIN_RETURN", START, 0);
        assertThat(fees()).isEmpty();
        assertThat(rides.payloads("EV-RNT-02")).isEmpty();
    }

    private void assertEnded(String reason, OffsetDateTime endedAt, int feeRevision) {
        Map<String, Object> rental = rides.rental(id);
        assertThat(rental)
                .containsEntry("status", "ENDED")
                .containsEntry("end_reason", reason)
                .containsEntry("fee_revision", feeRevision);
        assertThat(fixture.count("rental WHERE rental_id = '%s' AND ended_at = '%s'".formatted(id, endedAt)))
                .as("종료 시각 %s", rental.get("ended_at"))
                .isOne();
    }

    /** 그 단말이 푼 대여로 바꾼다. */
    private void issueRequestTo(TestDevice owner) {
        fixture.jdbc()
                .sql("UPDATE rent_request SET device_key = decode(?, 'base64')")
                .param(owner.publicKey())
                .update();
    }

    private void removeFeeItems() {
        fixture.jdbc().sql("""
                        UPDATE rental SET policy_version = NULL, charge_unit_minutes = NULL, unit_fee = NULL,
                            grace_minutes = NULL, theft_hours = NULL
                        """).update();
    }

    private List<String> fees() {
        return fixture.texts(
                "SELECT concat_ws(':', revision, amount, end_reason) FROM rental_fee ORDER BY rental_id, revision");
    }

    private int stock(String stationId) {
        return fixture.jdbc()
                .sql("SELECT available_count FROM station_stock WHERE station_id = ?")
                .param(stationId)
                .query(Integer.class)
                .single();
    }

    private JsonNode only(String eventType) {
        List<JsonNode> payloads = rides.payloads(eventType);
        assertThat(payloads).hasSize(1);
        return payloads.getFirst();
    }
}
