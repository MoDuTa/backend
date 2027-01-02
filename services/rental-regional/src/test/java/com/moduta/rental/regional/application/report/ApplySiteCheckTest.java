package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.bike.RestoreFoundBike;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeCommand;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand.SiteResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult.BikeState;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 자전거는 하루 전부터 S1에 대기로 있고, 관리자가 08:55에 현장을 확인했다. */
@CopyTest
class ApplySiteCheckTest {

    private static final String OTHER_STATION = "001-S2";
    private static final OffsetDateTime CHECKED_AT = START.minusMinutes(5);

    @Autowired
    ApplySiteCheck applySiteCheck;

    @Autowired
    RestoreFoundBike restoreFoundBike;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    StationPort stationPort;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        applyStationChange.execute(station(OTHER_STATION, 1, "OPERATING"), false);
        fixture.setStock(STATION, 3, 1);
        fixture.setStock(OTHER_STATION, 5, 1);
        FieldSetup.place(fixture.jdbc(), "IDLE");
    }

    @Test
    @DisplayName("F-RNT-25 미발견: 분실로 바꾸고 놓여 있던 대여소를 남기며, 결정 이력 번호를 근거로 점검을 요청하고 재고를 줄인다")
    void losesBike() {
        ApplySiteCheckResult result = applySiteCheck.execute(notFound("D1", CHECKED_AT));

        assertThat(result.rejectCode()).isNull();
        assertThat(result.siteResult()).isEqualTo(SiteResult.NOT_FOUND);
        assertState(result, UsageStatus.UNRECOVERED, "LOST", null, START);
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("unrecovered_reason", "LOST")
                .containsEntry("lost_cause", "NOT_FOUND")
                .containsEntry("pre_lost_station_id", STATION)
                .containsEntry("current_station_id", null)
                .containsEntry("is_long_unrecovered", false);
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "IDLE")
                .containsEntry("to_status", "UNRECOVERED")
                .containsEntry("to_reason", "LOST")
                .containsEntry("from_station_id", STATION)
                .containsEntry("to_station_id", null)
                .containsEntry("cause_type", "NOT_FOUND")
                .containsEntry("cause_id", "D1");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .singleElement()
                .satisfies(event -> assertThat(event.payload()).isEqualTo(json("""
                        {"bikeNo":"001-000001","reasonType":"UNRECOVERED","action":"SET","setSeq":1,"basisId":"D1",
                         "occurredAt":"2026-12-24T08:55:00+09:00"}
                        """)));
        assertStock(2, 5);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-25 위치 정정: 대기는 그대로 두고 현재 대여소와 두 대여소의 재고를 바꾼다")
    void relocatesBike() {
        ApplySiteCheckResult result = applySiteCheck.execute(relocated("D1", OTHER_STATION, CHECKED_AT));

        assertThat(result.rejectCode()).isNull();
        assertState(result, UsageStatus.IDLE, null, OTHER_STATION, START);
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", OTHER_STATION);
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "IDLE")
                .containsEntry("to_status", "IDLE")
                .containsEntry("from_station_id", STATION)
                .containsEntry("to_station_id", OTHER_STATION)
                .containsEntry("cause_type", "LOCATION_FIX")
                .containsEntry("cause_id", "D1");
        assertStock(2, 6);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05"))
                .extracting(event -> event.payload().get("stationId").asString())
                .containsExactlyInAnyOrder(STATION, OTHER_STATION);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-25 위치 정정: 점검이 걸려 재고에 없던 자전거면 재고는 그대로 둔다")
    void relocatesInspectedBike() {
        fixture.restrict(BIKE, "BREAKDOWN_REPORT", null, 1);

        applySiteCheck.execute(relocated("D1", OTHER_STATION, CHECKED_AT));

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("current_station_id", OTHER_STATION);
        assertStock(3, 5);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-240 이미 그 대여소에 있으면 바꾼 시각까지 그대로 두고 바꾼 것과 같이 답한다. 먼저 확인한 다른 신고의 결정도 반영된다")
    void keepsSameStation() {
        ApplySiteCheckResult result = applySiteCheck.execute(relocated("D1", STATION, CHECKED_AT));

        assertThat(result.rejectCode()).isNull();
        assertState(result, UsageStatus.IDLE, null, STATION, START.minusDays(1));
        assertThat(fixture.count("bike_usage_history WHERE cause_type = 'LOCATION_FIX'"))
                .isZero();
        assertStock(3, 5);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
        assertThat(applySiteCheck
                        .execute(notFound("D2", CHECKED_AT.minusMinutes(10)))
                        .rejectCode())
                .isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "UNPLACED,NOT_FOUND",
        "RENT_PENDING,NOT_FOUND",
        "RIDING,NOT_FOUND",
        "TEMP_LOCKED,RELOCATED",
        "IN_TRANSIT,RELOCATED",
        "IN_REPAIR,NOT_FOUND",
        "UNRECOVERED,NOT_FOUND",
        "UNRECOVERED,RELOCATED"
    })
    @DisplayName("F-RNT-25 E1 그사이 대여되거나 차량에 실려 대기가 아니면 거절하고 현재 상태를 돌려준다")
    void rejectsOtherStatus(String status, SiteResult siteResult) {
        FieldSetup.place(fixture.jdbc(), status);

        ApplySiteCheckResult result = applySiteCheck.execute(
                command(BIKE, "D1", siteResult, siteResult == SiteResult.RELOCATED ? OTHER_STATION : null, CHECKED_AT));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATE_MISMATCH);
        assertState(
                result,
                UsageStatus.valueOf(status),
                status.equals("UNRECOVERED") ? "THEFT" : null,
                null,
                START.minusDays(1));
        assertUnchanged(status, null);
    }

    @ParameterizedTest
    @EnumSource(SiteResult.class)
    @DisplayName("F-RNT-25 E1 현장을 확인한 뒤에 rental이 바꿔 저장한 자전거면 거절한다. 같은 시각이면 받는다")
    void rejectsLateDecision(SiteResult siteResult) {
        String stationId = siteResult == SiteResult.RELOCATED ? OTHER_STATION : null;

        ApplySiteCheckResult late = applySiteCheck.execute(
                command(BIKE, "D1", siteResult, stationId, START.minusDays(1).minusSeconds(1)));

        assertThat(late.rejectCode()).isEqualTo(RejectCode.STATE_MISMATCH);
        assertState(late, UsageStatus.IDLE, null, STATION, START.minusDays(1));
        assertUnchanged("IDLE", STATION);
        assertThat(applySiteCheck
                        .execute(command(BIKE, "D2", siteResult, stationId, START.minusDays(1)))
                        .rejectCode())
                .isNull();
    }

    @Test
    @DisplayName("F-RNT-25 E2 다른 지자체 자전거와 사본에 없는 자전거는 현재 상태를 비워 거절하고, 다른 지자체 대여소는 현재 상태와 함께 거절한다")
    void rejectsOtherTenant() {
        ApplySiteCheckResult otherBike =
                applySiteCheck.execute(command("002-000001", "D1", SiteResult.NOT_FOUND, null, CHECKED_AT));
        assertThat(otherBike)
                .isEqualTo(new ApplySiteCheckResult("D1", SiteResult.NOT_FOUND, RejectCode.OTHER_TENANT, null));

        ApplySiteCheckResult unregistered =
                applySiteCheck.execute(command("001-000009", "D2", SiteResult.RELOCATED, OTHER_STATION, CHECKED_AT));
        assertThat(unregistered)
                .isEqualTo(new ApplySiteCheckResult("D2", SiteResult.RELOCATED, RejectCode.BIKE_NOT_REGISTERED, null));

        ApplySiteCheckResult otherStation = applySiteCheck.execute(relocated("D3", "002-S1", CHECKED_AT));
        assertThat(otherStation.rejectCode()).isEqualTo(RejectCode.OTHER_TENANT);
        assertState(otherStation, UsageStatus.IDLE, null, STATION, START.minusDays(1));
        assertUnchanged("IDLE", STATION);
        verifyNoInteractions(stationPort);
    }

    @Test
    @DisplayName("API-RNT-33 사본에 없는 대여소로는 정정하지 않는다. 응답과 따로 station에 그 대여소를 물어, 새 번호로 다시 결정하면 반영된다")
    void rejectsUnknownStation() {
        when(stationPort.getSnapshots(List.of("001-S9"))).thenReturn(new SnapshotBatch<>(List.of(), 0));

        ApplySiteCheckResult result = applySiteCheck.execute(relocated("D1", "001-S9", CHECKED_AT));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATION_NOT_FOUND);
        assertState(result, UsageStatus.IDLE, null, STATION, START.minusDays(1));
        assertUnchanged("IDLE", STATION);
        verify(stationPort, timeout(5000)).getSnapshots(List.of("001-S9"));

        applyStationChange.execute(station("001-S9", 1, "OPERATING"), false);
        fixture.setStock("001-S9", 0, 1);
        assertThat(applySiteCheck.execute(relocated("D1", "001-S9", CHECKED_AT)).rejectCode())
                .isEqualTo(RejectCode.STATION_NOT_FOUND);
        assertThat(applySiteCheck.execute(relocated("D2", "001-S9", CHECKED_AT)).rejectCode())
                .isNull();
    }

    @Test
    @DisplayName("D-RNT-234 미발견을 반영한 뒤 자전거를 찾았어도 같은 결정 이력 번호에는 처음 결과를 돌려주고 다시 분실로 바꾸지 않는다")
    void returnsFirstResult() {
        ApplySiteCheckResult first = applySiteCheck.execute(notFound("D1", CHECKED_AT));
        clock.advance(Duration.ofMinutes(10));
        restoreFoundBike.execute(RestoreFoundBikeCommand.builder()
                .bikeNo(BIKE)
                .stationId(OTHER_STATION)
                .adminId("A1")
                .build());

        ApplySiteCheckResult again = applySiteCheck.execute(notFound("D1", CHECKED_AT));

        assertThat(again)
                .usingRecursiveComparison()
                .withEqualsForType(OffsetDateTime::isEqual, OffsetDateTime.class)
                .isEqualTo(first);
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", OTHER_STATION);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
    }

    @Test
    @DisplayName("D-RNT-234 같은 결정 이력 번호로 대여소, 확인 시각, 신고 번호가 다르거나 미발견과 위치 정정이 바뀌어 오면 거절한다")
    void rejectsConflict() {
        applySiteCheck.execute(relocated("D1", OTHER_STATION, CHECKED_AT));

        assertConflict(relocated("D1", STATION, CHECKED_AT));
        assertConflict(relocated("D1", OTHER_STATION, CHECKED_AT.plusSeconds(1)));
        assertConflict(notFound("D1", CHECKED_AT));
        assertConflict(ApplySiteCheckCommand.builder()
                .bikeNo(BIKE)
                .reportId("P9")
                .decisionId("D1")
                .siteResult(SiteResult.RELOCATED)
                .stationId(OTHER_STATION)
                .checkedAt(CHECKED_AT)
                .build());
        assertUnrecoveredIsZero();

        clock.advance(Duration.ofMinutes(10));
        applySiteCheck.execute(notFound("D2", START.plusMinutes(5)));
        assertConflict(relocated("D2", OTHER_STATION, START.plusMinutes(5)));
        assertThat(fixture.count("external_request")).isEqualTo(2);
    }

    private void assertUnrecoveredIsZero() {
        assertThat(fixture.count("bike_usage WHERE usage_status = 'UNRECOVERED'"))
                .isZero();
    }

    private void assertConflict(ApplySiteCheckCommand command) {
        assertThatThrownBy(() -> applySiteCheck.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }

    private static void assertState(
            ApplySiteCheckResult result,
            UsageStatus status,
            @Nullable String unrecoveredReason,
            @Nullable String stationId,
            OffsetDateTime changedAt) {
        assertThat(result.bike())
                .usingRecursiveComparison()
                .withEqualsForType(OffsetDateTime::isEqual, OffsetDateTime.class)
                .isEqualTo(new BikeState(BIKE, status, unrecoveredReason, stationId, changedAt));
    }

    private void assertUnchanged(String status, @Nullable String stationId) {
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", status)
                .containsEntry("current_station_id", stationId);
        assertStock(3, 5);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
        assertThat(fixture.count("usage_restriction")).isZero();
    }

    private void assertStock(int atStation, int atOther) {
        assertThat(fixture.count("station_stock WHERE station_id = '001-S1' AND available_count = " + atStation))
                .isOne();
        assertThat(fixture.count("station_stock WHERE station_id = '001-S2' AND available_count = " + atOther))
                .isOne();
    }

    private static ApplySiteCheckCommand notFound(String decisionId, OffsetDateTime checkedAt) {
        return command(BIKE, decisionId, SiteResult.NOT_FOUND, null, checkedAt);
    }

    private static ApplySiteCheckCommand relocated(String decisionId, String stationId, OffsetDateTime checkedAt) {
        return command(BIKE, decisionId, SiteResult.RELOCATED, stationId, checkedAt);
    }

    private static ApplySiteCheckCommand command(
            String bikeNo,
            String decisionId,
            SiteResult siteResult,
            @Nullable String stationId,
            OffsetDateTime checkedAt) {
        return ApplySiteCheckCommand.builder()
                .bikeNo(bikeNo)
                .reportId("P1")
                .decisionId(decisionId)
                .siteResult(siteResult)
                .stationId(stationId)
                .checkedAt(checkedAt)
                .build();
    }
}
