package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.rental.regional.application.bike.RestoreFoundBike;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeCommand;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveStatusReport;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.field.ApplyScan;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.application.field.dto.ApplyScanCommand;
import com.moduta.rental.regional.application.field.dto.ScanType;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand.SiteResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.request.RejectCode;
import com.moduta.rental.regional.domain.station.StationStockRepository;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RNT-09와 F-RNT-25가 서로, 그리고 스캔이나 대여와 겹칠 때 */
@CopyTest
class FindingConcurrencyTest {

    private static final long HOUR = 3_600_000;
    private static final String OTHER_BIKE = "001-000002";
    private static final String OTHER_STATION = "001-S2";
    private static final String BEACON = "001-B017";

    @Autowired
    RestoreFoundBike restoreFoundBike;

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    ApplySiteCheck applySiteCheck;

    @Autowired
    ApplyBreakdownReport applyBreakdownReport;

    @Autowired
    ApplyScan applyScan;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    BikeUsageRepository usages;

    @Autowired
    StationStockRepository stocks;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void register() {
        device = TestDevice.on(BIKE);
        applyBikeChange.execute(device.asset(1));
        applyBikeChange.execute(bike(OTHER_BIKE, 1, "ACTIVE"));
        applyStationChange.execute(station(STATION, 1, "OPERATING", BEACON), false);
        applyStationChange.execute(station(OTHER_STATION, 1, "OPERATING"), false);
        fixture.setStock(STATION, 3, 1);
        fixture.setStock(OTHER_STATION, 5, 1);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-09 E1 관리자의 발견 처리와 회수 스캔이 함께 오면, 회수가 먼저일 때 발견 처리를 거절하고 어느 순서든 회수 중으로 끝난다")
    void yieldsToRecovery() {
        FieldSetup.place(fixture.jdbc(), "UNRECOVERED");

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    restoreFoundBike.execute(finding(OTHER_STATION));
                    return true;
                },
                () -> recover());

        assertThat(outcomes.getLast().value()).isTrue();
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IN_TRANSIT")
                .containsEntry("current_station_id", null);
        // 발견 처리가 먼저면 늘었다가 회수로 줄고, 나중이면 거절된다
        if (outcomes.getFirst().error() != null) {
            assertThat(((BusinessException) outcomes.getFirst().error()).getErrorCode())
                    .isEqualTo(RentalErrorCode.RNT_BIKE_NOT_UNRECOVERED);
            assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).isEmpty();
        }
        assertStock(3, 5);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-09 A1 자동 발견과 회수 스캔이 함께 와도 차량에 실린 자전거를 대기로 되돌리지 않는다")
    void keepsRecoveredBike() {
        FieldSetup.place(fixture.jdbc(), "UNRECOVERED");
        ReceiveDeviceMessageCommand report = lockedWithBeacon();

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    receiveStatusReport.execute(report);
                    return true;
                },
                () -> recover());

        assertThat(outcomes).extracting(Outcome::value).containsExactly(true, true);
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IN_TRANSIT")
                .containsEntry("current_station_id", null);
        assertStock(3, 5);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-09 자동 발견과 관리자의 발견 처리가 함께 오면 하나만 처리하고 재고는 한 번만 늘어난다")
    void findsOnce() {
        FieldSetup.place(fixture.jdbc(), "UNRECOVERED");
        ReceiveDeviceMessageCommand report = lockedWithBeacon();

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    receiveStatusReport.execute(report);
                    return true;
                },
                () -> {
                    restoreFoundBike.execute(finding(OTHER_STATION));
                    return true;
                });

        boolean isFoundByAdmin = outcomes.getLast().error() == null;
        assertThat(outcomes.getFirst().error()).isNull();
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", isFoundByAdmin ? OTHER_STATION : STATION);
        assertThat(fixture.count("bike_usage_history WHERE to_status = 'IDLE'")).isOne();
        assertThat(fixture.count("anomaly")).isEqualTo(isFoundByAdmin ? 0 : 1);
        assertStock(isFoundByAdmin ? 3 : 4, isFoundByAdmin ? 6 : 5);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-25 E1 미발견과 대여 선점이 함께 오면 하나만 되고 재고는 한 번만 줄어든다")
    void yieldsToRent() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> applySiteCheck
                                .execute(siteCheck(BIKE, "D1", SiteResult.NOT_FOUND, null))
                                .rejectCode()
                        == null,
                () -> transaction.execute(tx -> occupy()));

        assertThat(outcomes).extracting(Outcome::value).containsExactlyInAnyOrder(true, false);
        assertStock(2, 5);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-25 E1 미발견과 수거 스캔이 함께 오면 하나만 반영하고 재고는 한 번만 줄어든다")
    void appliesNotFoundOrCollect() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        var outcomes = ConcurrentCalls.<@Nullable RejectCode>together(
                () -> applySiteCheck
                        .execute(siteCheck(BIKE, "D1", SiteResult.NOT_FOUND, null))
                        .rejectCode(),
                () -> applyScan.execute(scan(ScanType.COLLECT)).rejectCode());

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes).extracting(Outcome::value).containsExactlyInAnyOrder(null, RejectCode.STATE_MISMATCH);
        assertStock(2, 5);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-25 두 자전거의 대여소를 서로 바꾸는 위치 정정이 함께 와도 서로 기다리지 않고 재고가 맞는다")
    void swapsStations() {
        FieldSetup.place(fixture.jdbc(), BIKE, "IDLE", STATION);
        FieldSetup.place(fixture.jdbc(), OTHER_BIKE, "IDLE", OTHER_STATION);

        var outcomes = ConcurrentCalls.together(
                () -> applySiteCheck.execute(siteCheck(BIKE, "D1", SiteResult.RELOCATED, OTHER_STATION)),
                () -> applySiteCheck.execute(siteCheck(OTHER_BIKE, "D2", SiteResult.RELOCATED, STATION)));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes).extracting(outcome -> outcome.value().rejectCode()).containsOnlyNulls();
        assertStock(3, 5);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(4);
    }

    @RepeatedTest(10)
    @DisplayName("D-RNT-234 같은 결정 이력 번호가 함께 와도 한 번만 반영하고 둘 다 같은 결과를 받는다")
    void appliesDecisionOnce() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        var outcomes =
                ConcurrentCalls.twice(() -> applySiteCheck.execute(siteCheck(BIKE, "D1", SiteResult.NOT_FOUND, null)));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes).extracting(outcome -> outcome.value().rejectCode()).containsOnlyNulls();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
        assertStock(2, 5);
    }

    @RepeatedTest(10)
    @DisplayName("D-RNT-234 같은 신고 번호가 함께 와도 점검을 한 번만 요청하고 둘 다 같은 순번을 받는다")
    void appliesReportOnce() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        var outcomes = ConcurrentCalls.twice(() -> applyBreakdownReport.execute(breakdown("P1")));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes).extracting(outcome -> outcome.value().setSeq()).containsExactly(1L, 1L);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
        assertStock(2, 5);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-25 고장 신고와 위치 정정이 함께 와도 재고는 원래 대여소에서만 한 번 줄어든다")
    void countsOnceWithBreakdown() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> applyBreakdownReport.execute(breakdown("P1")).rejectCode() == null,
                () -> applySiteCheck
                                .execute(siteCheck(BIKE, "D1", SiteResult.RELOCATED, OTHER_STATION))
                                .rejectCode()
                        == null);

        assertThat(outcomes).extracting(Outcome::value).containsExactly(true, true);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("current_station_id", OTHER_STATION);
        assertStock(2, 5);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-25 고장 신고와 미발견이 함께 와도 둘 다 반영하고 재고는 한 번만 줄어든다")
    void countsOnceWithBreakdownAndLoss() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> applyBreakdownReport.execute(breakdown("P1")).rejectCode() == null,
                () -> applySiteCheck
                                .execute(siteCheck(BIKE, "D1", SiteResult.NOT_FOUND, null))
                                .rejectCode()
                        == null);

        assertThat(outcomes).extracting(Outcome::value).containsExactly(true, true);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNRECOVERED");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(2);
        assertStock(2, 5);
    }

    private boolean recover() {
        return applyScan.execute(scan(ScanType.RECOVER)).rejectCode() == null;
    }

    /** 대여 승인의 선점처럼 이용 정보를 잠근 뒤 대기에서 뺀다. */
    private boolean occupy() {
        if (usages.lockAndFindIdleStation(BIKE).isEmpty()) {
            return false;
        }
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'RENT_PENDING', rent_request_id = 'R1' WHERE bike_no = ?")
                .param(BIKE)
                .update();
        return stocks.decreaseIfAvailable(STATION, START).isPresent();
    }

    private void assertStock(int atStation, int atOther) {
        assertThat(fixture.count("station_stock WHERE station_id = '001-S1' AND available_count = " + atStation))
                .isOne();
        assertThat(fixture.count("station_stock WHERE station_id = '001-S2' AND available_count = " + atOther))
                .isOne();
    }

    private ReceiveDeviceMessageCommand lockedWithBeacon() {
        Map<String, Object> body = device.statusBody(3, HOUR, "LOCKED");
        body.put("beacon", Map.of("tenantId", "001", "beaconId", BEACON, "rssi", -55, "bootNo", 3, "elapsedMs", HOUR));
        return device.message(body);
    }

    private static RestoreFoundBikeCommand finding(String stationId) {
        return RestoreFoundBikeCommand.builder()
                .bikeNo(BIKE)
                .stationId(stationId)
                .adminId("A1")
                .build();
    }

    private static ApplyScanCommand scan(ScanType type) {
        return ApplyScanCommand.builder()
                .bikeNo(BIKE)
                .scanId("S1")
                .scanType(type)
                .stationId(STATION)
                .scannedAt(START)
                .build();
    }

    private static ApplyBreakdownReportCommand breakdown(String reportId) {
        return ApplyBreakdownReportCommand.builder()
                .bikeNo(BIKE)
                .reportId(reportId)
                .faultType("BRAKE")
                .reportedAt(START)
                .build();
    }

    private static ApplySiteCheckCommand siteCheck(
            String bikeNo, String decisionId, SiteResult siteResult, @Nullable String stationId) {
        return ApplySiteCheckCommand.builder()
                .bikeNo(bikeNo)
                .reportId("P1")
                .decisionId(decisionId)
                .siteResult(siteResult)
                .stationId(stationId)
                .checkedAt(START)
                .build();
    }
}
