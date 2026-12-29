package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.dto.ApplyScanCommand;
import com.moduta.rental.regional.application.field.dto.ApplyScanResult;
import com.moduta.rental.regional.application.field.dto.ScanType;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@CopyTest
class ApplyScanTest {

    private static final String CENTER = "C1";

    @Autowired
    ApplyScan applyScan;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    BikePort bikePort;

    @Autowired
    StationPort stationPort;

    @MockitoSpyBean
    StationCopyRepository stations;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        fixture.setStock(STATION, 3, 1);
    }

    @Test
    @DisplayName("F-RNT-24 수거: 그 대여소의 대기 자전거를 운송 중으로 바꾸고 재고를 하나 줄인다")
    void collects() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.COLLECT, STATION));

        assertThat(result)
                .isEqualTo(ApplyScanResult.builder()
                        .scanId("S1")
                        .usageStatus(UsageStatus.IN_TRANSIT)
                        .isInspection(false)
                        .build());
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IN_TRANSIT")
                .containsEntry("current_station_id", null);
        assertThat(fixture.count("bike_usage WHERE state_changed_at = '2026-12-24T09:00:00+09:00'"))
                .isOne();
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "IDLE")
                .containsEntry("to_status", "IN_TRANSIT")
                .containsEntry("from_station_id", STATION)
                .containsEntry("to_station_id", null)
                .containsEntry("cause_type", "COLLECT")
                .containsEntry("cause_id", "S1");
        assertStock(2, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-RNT-24 수거: 점검이 걸린 자전거도 받고 응답에 점검 여부를 담는다. 이미 빠진 재고는 다시 줄이지 않는다")
    void collectsInspection(boolean isAppliedByBike) {
        FieldSetup.place(fixture.jdbc(), "IDLE");
        inspect(isAppliedByBike);

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.COLLECT, STATION));

        assertThat(result.rejectCode()).isNull();
        assertThat(result.isInspection()).isTrue();
        assertStock(3, 0);
    }

    @Test
    @DisplayName("F-RNT-24 회수: 대기 자전거를 운송 중으로 바꾸고 재고를 하나 줄인다")
    void recoversIdle() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.RECOVER, null));

        assertThat(result.usageStatus()).isEqualTo(UsageStatus.IN_TRANSIT);
        assertThat(FieldSetup.lastHistory(fixture.jdbc())).containsEntry("cause_type", "RECOVER");
        assertStock(2, 1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-24 회수: 장기 미회수 자전거를 회수하면 표시를 N으로 돌리고 다음 차수로 알린다")
    void recoversLongUnrecovered() {
        FieldSetup.place(fixture.jdbc(), "UNRECOVERED");
        fixture.jdbc().sql("""
                        UPDATE bike_usage
                        SET unrecovered_reason = 'LOST', lost_cause = 'AUTO', pre_lost_station_id = '001-S1',
                            is_long_unrecovered = true, long_change_seq = 4, long_resend_at = :now,
                            recovery_failed_at = :now
                        """).param("now", START.minusHours(1)).update();

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.RECOVER, null));

        assertThat(result.rejectCode()).isNull();
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IN_TRANSIT")
                .containsEntry("unrecovered_reason", null)
                .containsEntry("lost_cause", null)
                .containsEntry("pre_lost_station_id", null)
                .containsEntry("recovery_failed_at", null)
                .containsEntry("is_long_unrecovered", false)
                .containsEntry("long_change_seq", 5L)
                .containsEntry("long_resend_at", null);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.topic()).isEqualTo("001.rental.long-unrecovered-changed");
                    assertThat(event.messageKey()).isEqualTo(BIKE);
                    assertThat(event.payload()).isEqualTo(json("""
                    {"bikeNo":"001-000001","isLongUnrecovered":false,"longChangeSeq":5,
                     "changedAt":"2026-12-24T09:00:00+09:00"}
                    """));
                });
        assertStock(3, 0);
    }

    @ParameterizedTest
    @CsvSource({"UNPLACED,true", "IN_TRANSIT,false"})
    @DisplayName("F-RNT-24 거치: 운송 중이나 미배치 자전거를 대여소에 놓고 재고를 하나 늘린다. 미배치였으면 첫 거치다")
    void docks(String status, boolean isFirstDock) {
        FieldSetup.place(fixture.jdbc(), status);

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.DOCK, STATION));

        assertThat(result)
                .isEqualTo(ApplyScanResult.builder()
                        .scanId("S1")
                        .usageStatus(UsageStatus.IDLE)
                        .currentStationId(STATION)
                        .isInspection(false)
                        .isFirstDock(isFirstDock)
                        .build());
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("current_station_id", STATION);
        assertStock(4, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-RNT-24 E8 LTE 이상만 있는 자전거는 bike가 반영하기 전이나 뒤나 거치를 받고, 빌릴 수 없으므로 재고는 늘리지 않는다")
    void docksLteFault(boolean isAppliedByBike) {
        FieldSetup.place(fixture.jdbc(), "IN_TRANSIT");
        FieldSetup.restrict(fixture.jdbc(), "LTE_FAULT", 1, isAppliedByBike ? 1 : 0);
        if (isAppliedByBike) {
            FieldSetup.setOperationStatus(fixture.jdbc(), "DEVICE_CHECK", true);
        }

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.DOCK, STATION));

        assertThat(result.usageStatus()).isEqualTo(UsageStatus.IDLE);
        assertThat(result.isInspection()).isFalse();
        assertStock(3, 0);
    }

    @ParameterizedTest
    @CsvSource({"CENTER_LOAD,UNPLACED,IN_TRANSIT", "CENTER_UNLOAD,IN_TRANSIT,UNPLACED"})
    @DisplayName("F-RNT-24 센터 상차는 미배치를 운송 중으로, 센터 하차는 운송 중을 미배치로 바꾼다")
    void movesAtCenter(ScanType type, String from, String to) {
        FieldSetup.place(fixture.jdbc(), from);

        ApplyScanResult result = applyScan.execute(scan("S1", type, null));

        assertThat(result.rejectCode()).isNull();
        assertThat(result.usageStatus()).hasToString(to);
        assertThat(FieldSetup.lastHistory(fixture.jdbc())).containsEntry("cause_type", type.name());
        assertStock(3, 0);
    }

    @Test
    @DisplayName("F-RNT-24 E1 다른 대여소에 있거나 다른 지자체의 자전거면 '이 작업 자전거 아님'으로 거절한다")
    void rejectsOtherTask() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        ApplyScanResult otherStation = applyScan.execute(scan("S1", ScanType.COLLECT, "001-S2"));
        ApplyScanResult otherTenant = applyScan.execute(command("002-000001", "S2", ScanType.COLLECT, "001-S1"));

        assertThat(otherStation.rejectCode()).isEqualTo(RejectCode.NOT_TASK_BIKE);
        assertThat(otherStation.usageStatus()).isEqualTo(UsageStatus.IDLE);
        assertThat(otherStation.currentStationId()).isEqualTo(STATION);
        assertThat(otherTenant)
                .isEqualTo(ApplyScanResult.builder()
                        .scanId("S2")
                        .rejectCode(RejectCode.NOT_TASK_BIKE)
                        .build());
        assertUnchanged("IDLE");
    }

    @ParameterizedTest
    @CsvSource({
        "COLLECT,RENT_PENDING", "COLLECT,RIDING", "COLLECT,TEMP_LOCKED", "COLLECT,IN_TRANSIT", "COLLECT,UNRECOVERED",
        "RECOVER,RENT_PENDING", "RECOVER,RIDING", "RECOVER,TEMP_LOCKED", "RECOVER,IN_TRANSIT", "RECOVER,IN_REPAIR",
        "DOCK,IDLE", "DOCK,RIDING", "DOCK,TEMP_LOCKED", "DOCK,IN_REPAIR", "DOCK,UNRECOVERED",
        "CENTER_LOAD,IN_TRANSIT", "CENTER_LOAD,IN_REPAIR", "CENTER_UNLOAD,UNPLACED", "CENTER_UNLOAD,RIDING"
    })
    @DisplayName("F-RNT-24 E2 이용 상태가 맞지 않으면 바꾸지 않고 지금 상태를 돌려준다. 대여 중인 자전거는 어느 스캔으로도 바뀌지 않는다")
    void rejectsState(ScanType type, String status) {
        FieldSetup.place(fixture.jdbc(), status);

        ApplyScanResult result = applyScan.execute(scan("S1", type, STATION));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATE_MISMATCH);
        assertThat(result.usageStatus()).hasToString(status);
        assertUnchanged(status);
    }

    @ParameterizedTest
    @CsvSource({"WAIT_INSTALL,WAIT_INSTALL", "PAUSED,PAUSED", "CLOSED,CLOSED", ",WAIT_INSTALL"})
    @DisplayName("F-RNT-24 E3 운영하지 않거나 사본에 없는 대여소면 거절하고 운영 상태를 알려 준다. 응답과 따로 station에 그 대여소를 묻는다")
    void rejectsStation(@Nullable String copied, String answered) {
        FieldSetup.place(fixture.jdbc(), "IN_TRANSIT");
        if (copied != null) {
            applyStationChange.execute(station("001-S2", 1, copied), false);
        }
        when(stationPort.getSnapshots(List.of("001-S2"))).thenReturn(new SnapshotBatch<>(List.of(), 0));

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.DOCK, "001-S2"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATION_NOT_OPERATING);
        assertThat(result.stationStatus()).isEqualTo(answered);
        assertUnchanged("IN_TRANSIT");
        verify(stationPort, timeout(5000)).getSnapshots(List.of("001-S2"));
    }

    @Test
    @DisplayName("F-RNT-24 E3 다른 지자체의 대여소면 거절한다. 원본에 물을 수 없으므로 사본은 맞추지 않는다")
    void rejectsOtherTenantStation() {
        FieldSetup.place(fixture.jdbc(), "IN_TRANSIT");

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.DOCK, "002-S1"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATION_OTHER_TENANT);
        assertThat(result.stationStatus()).isNull();
        assertUnchanged("IN_TRANSIT");
        verifyNoInteractions(stationPort);
    }

    @ParameterizedTest
    @CsvSource({
        "DOCK,IN_TRANSIT,true",
        "DOCK,UNPLACED,false",
        "CENTER_LOAD,UNPLACED,true",
        "CENTER_LOAD,UNPLACED,false",
        "CENTER_UNLOAD,IN_TRANSIT,true",
        "CENTER_UNLOAD,IN_TRANSIT,false"
    })
    @DisplayName("F-RNT-24 E8 점검이 걸린 자전거의 거치·센터 상차·센터 하차는 bike가 반영하기 전이나 뒤나 거절한다")
    void rejectsInspection(ScanType type, String status, boolean isAppliedByBike) {
        FieldSetup.place(fixture.jdbc(), status);
        inspect(isAppliedByBike);

        // 운영하지 않는 대여소(E3)이고 공개키가 없어도(E9) 점검으로 답한다
        ApplyScanResult result = applyScan.execute(scan("S1", type, "001-S9"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.INSPECTION);
        assertThat(result.isInspection()).isTrue();
        assertUnchanged(status);
        verifyNoInteractions(stationPort, bikePort);
    }

    @Test
    @DisplayName("F-RNT-24 E9 단말 공개키가 없는 자전거의 거치는 거절하고, 응답과 따로 bike에 그 자전거를 물어 사본을 맞춘다")
    void rejectsUnlinkedDevice() {
        FieldSetup.place(fixture.jdbc(), "UNPLACED");
        FieldSetup.setOperationStatus(fixture.jdbc(), "ACTIVE", false);
        when(bikePort.getSnapshots(List.of(BIKE))).thenReturn(new SnapshotBatch<>(List.of(bike(BIKE, 2, "ACTIVE")), 0));

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.DOCK, STATION));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.DEVICE_UNLINKED);
        assertUnchanged("UNPLACED");
        verify(bikePort, timeout(5000)).getSnapshots(List.of(BIKE));
        await().untilAsserted(() ->
                assertThat(fixture.count("bike_copy WHERE bike_version = 2")).isOne());
        // 사본이 맞춰졌어도 자동으로 대기가 되지 않고, 새 스캔으로 다시 와야 거치된다
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNPLACED");
        assertThat(applyScan.execute(scan("S2", ScanType.DOCK, STATION)).rejectCode())
                .isNull();
    }

    @Test
    @DisplayName("F-RNT-24 E3 판정하는 사이에 대여소 사본이 바뀌어도 거절을 판정한 운영 상태로 답한다")
    void answersJudgedStationStatus() {
        FieldSetup.place(fixture.jdbc(), "IN_TRANSIT");
        doReturn(Optional.of("PAUSED"), Optional.of("OPERATING")).when(stations).findStatus("001-S2");
        when(stationPort.getSnapshots(List.of("001-S2"))).thenReturn(new SnapshotBatch<>(List.of(), 0));

        ApplyScanResult result = applyScan.execute(scan("S1", ScanType.DOCK, "001-S2"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATION_NOT_OPERATING);
        assertThat(result.stationStatus()).isEqualTo("PAUSED");
        verify(stationPort, timeout(5000)).getSnapshots(List.of("001-S2"));
    }

    @Test
    @DisplayName("F-RNT-24 E9 운영하지 않는 대여소이기도 하면 대여소 사유로 답한다")
    void prefersStationReason() {
        FieldSetup.place(fixture.jdbc(), "UNPLACED");
        FieldSetup.setOperationStatus(fixture.jdbc(), "ACTIVE", false);
        when(stationPort.getSnapshots(List.of("001-S2"))).thenReturn(new SnapshotBatch<>(List.of(), 0));

        assertThat(applyScan.execute(scan("S1", ScanType.DOCK, "001-S2")).rejectCode())
                .isEqualTo(RejectCode.STATION_NOT_OPERATING);
        verify(stationPort, timeout(5000)).getSnapshots(List.of("001-S2"));
        verifyNoInteractions(bikePort);
    }

    @Test
    @DisplayName("API-RNT-34 사본에 없는 자전거면 미등록으로 거절하고 그 결과를 남긴다")
    void rejectsUnregistered() {
        ApplyScanCommand command = command("001-000009", "S1", ScanType.DOCK, STATION);

        ApplyScanResult result = applyScan.execute(command);
        applyBikeChange.execute(bike("001-000009", 1, "ACTIVE"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.BIKE_NOT_REGISTERED);
        assertThat(result.usageStatus()).isNull();
        assertThat(applyScan.execute(command)).isEqualTo(result);
    }

    @Test
    @DisplayName("F-RNT-24 E5 같은 스캔이 다시 오면 그사이 상태가 바뀌었어도 처음 결과를 돌려주고 다시 반영하지 않는다")
    void returnsFirstResult() {
        FieldSetup.place(fixture.jdbc(), "IDLE");
        ApplyScanResult collected = applyScan.execute(scan("S1", ScanType.COLLECT, STATION));
        ApplyScanResult rejected = applyScan.execute(scan("S2", ScanType.COLLECT, STATION));
        applyScan.execute(scan("S3", ScanType.DOCK, STATION));
        clock.advance(Duration.ofHours(1));

        assertThat(applyScan.execute(scan("S1", ScanType.COLLECT, STATION))).isEqualTo(collected);
        assertThat(applyScan.execute(scan("S2", ScanType.COLLECT, STATION))).isEqualTo(rejected);

        assertThat(rejected.rejectCode()).isEqualTo(RejectCode.STATE_MISMATCH);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "IDLE");
        assertThat(fixture.count("external_request")).isEqualTo(3);
        assertThat(fixture.count("external_request WHERE request_id = 'S2' AND result_code = 'STATE_MISMATCH'"
                        + " AND observed_at = '2026-12-24T08:50:00+09:00'"))
                .isOne();
        assertStock(3, 2);
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("D-RNT-195 같은 번호가 다른 내용으로 오면 거절하고 처음 결과를 유지한다")
    void rejectsDifferentContent(Difference difference) {
        FieldSetup.place(fixture.jdbc(), "IDLE");
        ApplyScanResult first = applyScan.execute(scan("S1", ScanType.COLLECT, STATION));
        applyBikeChange.execute(bike("001-000002", 1, "ACTIVE"));
        ApplyScanCommand other = switch (difference) {
            case BIKE_NO -> command("001-000002", "S1", ScanType.COLLECT, STATION);
            case SCAN_TYPE -> scan("S1", ScanType.RECOVER, STATION);
            case STATION_ID -> scan("S1", ScanType.COLLECT, "001-S2");
            case SCANNED_AT ->
                ApplyScanCommand.builder()
                        .bikeNo(BIKE)
                        .scanId("S1")
                        .scanType(ScanType.COLLECT)
                        .taskId("T1")
                        .stationId(STATION)
                        .scannedAt(START)
                        .build();
        };

        assertThatThrownBy(() -> applyScan.execute(other))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
        assertThat(applyScan.execute(scan("S1", ScanType.COLLECT, STATION))).isEqualTo(first);
        assertThat(fixture.count("external_request")).isOne();
    }

    private enum Difference {
        BIKE_NO,
        SCAN_TYPE,
        STATION_ID,
        SCANNED_AT
    }

    /** @param isAppliedByBike 거짓이면 점검을 요청했지만 bike가 아직 반영하지 않은 때다 */
    private void inspect(boolean isAppliedByBike) {
        FieldSetup.restrict(fixture.jdbc(), "BREAKDOWN_REPORT", 1, isAppliedByBike ? 1 : 0);
        if (isAppliedByBike) {
            FieldSetup.setOperationStatus(fixture.jdbc(), "INSPECTION", false);
        }
    }

    private void assertUnchanged(String status) {
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", status);
        assertThat(fixture.count("bike_usage_history WHERE cause_type <> 'REGISTERED'"))
                .isZero();
        assertStock(3, 0);
    }

    private void assertStock(int availableCount, int eventCount) {
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", availableCount);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(eventCount);
    }

    private static ApplyScanCommand scan(String scanId, ScanType type, @Nullable String stationId) {
        return command(BIKE, scanId, type, stationId);
    }

    private static ApplyScanCommand command(String bikeNo, String scanId, ScanType type, @Nullable String stationId) {
        boolean isCenter = type == ScanType.CENTER_LOAD || type == ScanType.CENTER_UNLOAD;
        return ApplyScanCommand.builder()
                .bikeNo(bikeNo)
                .scanId(scanId)
                .scanType(type)
                .taskId("T1")
                .stationId(stationId)
                .centerId(isCenter ? CENTER : null)
                .scannedAt(START.minusMinutes(10))
                .build();
    }
}
