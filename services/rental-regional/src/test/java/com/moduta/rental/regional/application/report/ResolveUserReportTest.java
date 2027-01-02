package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.report.UserReports.resolution;
import static com.moduta.rental.regional.application.report.UserReports.resultCodes;
import static com.moduta.rental.regional.application.report.UserReports.returnFail;
import static com.moduta.rental.regional.application.report.UserReports.row;
import static com.moduta.rental.regional.application.report.UserReports.tempUnlockFail;
import static com.moduta.rental.regional.application.report.UserReports.theft;
import static com.moduta.rental.regional.application.report.UserReports.unlockFail;
import static com.moduta.rental.regional.application.ride.RideScenario.RETURN_STATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportCommand;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportCommand.ResolveUserReportCommandBuilder;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportResult;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportResult.Outcome;
import com.moduta.rental.regional.application.ride.ConvertOverdueRentals;
import com.moduta.rental.regional.application.ride.RideScenario;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.report.Resolution;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.sql.Date;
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
import tools.jackson.databind.JsonNode;

/** 09:00에 빌린 자전거의 반납 예정은 10:00, 도난 전환 예정은 14:00이다. 초과 요금은 5분에 200원이다. */
@RentTest
class ResolveUserReportTest {

    private static final OffsetDateTime CONVERTED_AT = START.plusHours(5);

    @Autowired
    ResolveUserReport resolveUserReport;

    @Autowired
    ApplyUnlockFailReport applyUnlockFailReport;

    @Autowired
    ApplyReturnFailReport applyReturnFailReport;

    @Autowired
    ApplyTheftReport applyTheftReport;

    @Autowired
    ConvertOverdueRentals convertOverdueRentals;

    @Autowired
    StationPort stations;

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void prepare() {
        device = rents.prepare();
    }

    // ---- A1. 반납 보정

    @Test
    @DisplayName("F-RNT-07 A1-1, S3: 마지막 잠금 시각에 관리자 반납 보정으로 끝내고 자전거를 고른 대여소에 대기로 둔다")
    void fixesReturnAtLastLock() {
        String id = rides.ride(device);
        moveTo(START.plusMinutes(80));
        rides.send(device, rides.lockedElsewhere(2, id));
        reportReturnFail(id, START.plusMinutes(90));
        moveTo(START.plusHours(3));
        rides.clearEvents();

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result.outcome()).isEqualTo(Outcome.FIXED);
        assertThat(result.rejectCode()).isNull();
        assertThat(result.reportStatus()).isEqualTo("FIXED");
        assertEnded(result, EndReason.ADMIN_RETURN, START.plusMinutes(80), RETURN_STATION);
        assertThat(result.fee().feeRevision()).isOne();
        assertThat(result.fee().feeAmount()).isEqualTo(800);
        assertThat(result.fee().correctionCause()).isNull();
        assertThat(result.fee().isFeeChanged()).isTrue();
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.IDLE);
        assertThat(result.bike().currentStationId()).isEqualTo(RETURN_STATION);
        assertThat(result.resolvedAt()).isAtSameInstantAs(START.plusHours(3));
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "TEMP_LOCKED")
                .containsEntry("to_status", "IDLE")
                .containsEntry("to_station_id", RETURN_STATION)
                .containsEntry("cause_type", "ADMIN_FIX")
                .containsEntry("cause_id", "D1");
        assertThat(row(fixture, "P1"))
                .containsEntry("status", "FIXED")
                .containsEntry("resolution", "RETURN_FIX")
                .containsEntry("decision_id", "D1")
                .containsEntry("resolved_by", "ADMIN-1");
        assertThat(stock(RETURN_STATION)).isOne();
        assertThat(only("EV-RNT-02").get("amount").asInt()).isEqualTo(800);
        assertThat(only("EV-RNT-03").get("endReason").asString()).isEqualTo("ADMIN_RETURN");
        assertThat(rides.payloads("EV-RNT-11")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-10")).isEmpty();
        assertThat(resultCodes(fixture)).containsExactly("D1:APPLIED", "P1:APPLIED");
    }

    @Test
    @DisplayName("F-RNT-07 A1-1, S3: 잠금 기록이 없으면 신고 시각에 끝내고, 점검이 걸린 자전거는 재고에 넣지 않는다")
    void fixesReturnAtReport() {
        String id = rides.ride(device);
        moveTo(START.plusMinutes(70));
        reportReturnFail(id, START.plusMinutes(70));
        fixture.restrict(BIKE, "BREAKDOWN_REPORT", null, 1);

        // 현장 확인 시각이 필요 없으면 받아도 쓰지 않는다
        ResolveUserReportResult result = resolve(builder("D1", Resolution.RETURN_FIX)
                .returnStationId(RETURN_STATION)
                .checkedAt(START.plusMinutes(65))
                .build());

        assertEnded(result, EndReason.ADMIN_RETURN, START.plusMinutes(70), RETURN_STATION);
        assertThat(fixture.count("station_stock WHERE station_id = '001-S2' AND available_count > 0"))
                .isZero();
    }

    @Test
    @DisplayName("F-RNT-07 A1-1, S3 E1: 고정한 요금 항목이 없으면 대여만 끝내고 요금은 미확정으로 비워 답한다")
    void fixesReturnWithoutFee() {
        String id = rides.ride(device);
        reportReturnFail(id, START);
        fixture.jdbc().sql("""
                        UPDATE rental SET policy_version = NULL, charge_unit_minutes = NULL, unit_fee = NULL,
                            grace_minutes = NULL, fee_cap = NULL, theft_hours = NULL
                        """).update();

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result.outcome()).isEqualTo(Outcome.FIXED);
        assertEnded(result, EndReason.ADMIN_RETURN, START, RETURN_STATION);
        assertThat(result.fee()).isNull();
        assertThat(rides.anomalies()).containsExactly("NO_FEE_ITEMS");
    }

    @Test
    @DisplayName("F-RNT-07 A1-1, D-RNT-177: 신고한 뒤 다시 탔으면 마지막으로 풀린 뒤의 현장 확인 시각에 끝낸다")
    void fixesReturnAtSiteCheck() {
        String id = rides.ride(device);
        reportThenRideAgain(id);

        ResolveUserReportResult result = resolve(builder("D1", Resolution.RETURN_FIX)
                .returnStationId(RETURN_STATION)
                .checkedAt(START.plusMinutes(50))
                .build());

        assertEnded(result, EndReason.ADMIN_RETURN, START.plusMinutes(50), RETURN_STATION);
    }

    @Test
    @DisplayName("F-RNT-07 A1, E5: 지금 대여 중이면 잠금 해제 실패 신고도 현장 확인 시각으로 반납 보정한다")
    void fixesUnlockFailureAtSiteCheck() {
        String id = rides.ride(device);
        moveTo(START.plusMinutes(20));
        report(tempUnlockFail("P1", id, START.plusMinutes(10)).build());

        ResolveUserReportResult result = resolve(builder("D1", Resolution.RETURN_FIX)
                .returnStationId(RETURN_STATION)
                .checkedAt(START.plusMinutes(15))
                .build());

        assertEnded(result, EndReason.ADMIN_RETURN, START.plusMinutes(15), RETURN_STATION);
    }

    @Test
    @DisplayName("F-RNT-07 A1-2, E3, S4: 도난 전환보다 먼저 잠갔으면 요금을 정정하고, 자전거는 되돌리되 점검은 유지한다")
    void correctsTheftAsReturn() {
        String id = rides.ride(device);
        moveTo(START.plusMinutes(80));
        rides.send(device, rides.lockedElsewhere(2, id));
        convertToTheft(id);
        reportReturnFail(id, CONVERTED_AT.plusMinutes(30));
        rides.clearEvents();

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result.outcome()).isEqualTo(Outcome.FIX_ACCEPTED);
        assertThat(result.reportStatus()).isEqualTo("FIXED");
        assertEnded(result, EndReason.ADMIN_RETURN, START.plusMinutes(80), RETURN_STATION);
        assertThat(result.fee().feeRevision()).isEqualTo(2);
        assertThat(result.fee().feeAmount()).isEqualTo(800);
        assertThat(result.fee().correctionCause()).isEqualTo("REPORT_RETURN");
        assertThat(result.fee().isFeeChanged()).isTrue();
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("unrecovered_reason", null)
                .containsEntry("current_station_id", RETURN_STATION);
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(rides.payloads("EV-RNT-03")).isEmpty();
        assertThat(rides.alerts()).isEmpty();
        assertThat(rides.payloads("EV-RNT-05")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-07 A1-2, D-RNT-84: 종료 시각이 도난 전환보다 앞이 아니면 사유와 요금은 두고 자전거만 되돌린다")
    void restoresBikeOnly() {
        String id = rides.ride(device);
        convertToTheft(id);
        reportReturnFail(id, CONVERTED_AT.plusMinutes(30));
        rides.clearEvents();

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result.outcome()).isEqualTo(Outcome.FIXED);
        assertEnded(result, EndReason.THEFT_CONVERTED, CONVERTED_AT, null);
        assertThat(result.fee().feeRevision()).isOne();
        assertThat(result.fee().feeAmount()).isEqualTo(9_600);
        assertThat(result.fee().isFeeChanged()).isFalse();
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.IDLE);
        assertThat(result.bike().currentStationId()).isEqualTo(RETURN_STATION);
        assertThat(rides.payloads("EV-RNT-02")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-07 A1-2, S4 4단계: 이미 회수해 옮겨 둔 자전거면 요금만 정정하고 자전거는 그대로 둔다")
    void keepsRecoveredBike() {
        String id = rides.ride(device);
        moveTo(START.plusMinutes(80));
        rides.send(device, rides.lockedElsewhere(2, id));
        convertToTheft(id);
        reportReturnFail(id, CONVERTED_AT.plusMinutes(30));
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'IDLE', unrecovered_reason = NULL, current_station_id = ?")
                .param(STATION)
                .update();

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result.outcome()).isEqualTo(Outcome.FIX_ACCEPTED);
        assertThat(result.bike().currentStationId()).isEqualTo(STATION);
    }

    // ---- A2. 요금 없이 종료

    @Test
    @DisplayName("F-RNT-07 A2-1, S3: 신고 시각에 0원으로 끝내고 자전거를 대여를 시작한 대여소에 대기로 둔다")
    void endsWithoutCharge() {
        String id = rides.ride(device);
        moveTo(START.plusHours(2));
        report(unlockFail("P1", id, START.plusMinutes(90)).build());
        int stockBefore = stock(STATION);

        ResolveUserReportResult result = resolve(command("D1", Resolution.NO_CHARGE_END));

        assertThat(result.outcome()).isEqualTo(Outcome.FIXED);
        assertEnded(result, EndReason.ADMIN_CLOSED, START.plusMinutes(90), null);
        assertThat(result.fee().feeAmount()).isZero();
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.IDLE);
        assertThat(result.bike().currentStationId()).isEqualTo(STATION);
        assertThat(rides.rental(id)).containsEntry("is_no_charge", true);
        assertThat(fixture.row("SELECT * FROM rental_end_record")).containsEntry("is_first_no_charge", true);
        assertThat(only("EV-RNT-02").get("isNoCharge").asBoolean()).isTrue();
        assertThat(only("EV-RNT-03").get("isNoCharge").asBoolean()).isTrue();
        assertThat(stock(STATION)).isEqualTo(stockBefore + 1);
    }

    @Test
    @DisplayName("F-RNT-07 A2-2, F-RNT-32: 신고 뒤 도난 전환됐으면 0원으로 정정하고 미이용 정정일을 남긴다")
    void correctsTheftWithoutCharge() {
        String id = rides.ride(device);
        convertToTheft(id);
        report(unlockFail("P1", id, START.plusMinutes(90)).build());
        rides.clearEvents();

        ResolveUserReportResult result = resolve(command("D1", Resolution.NO_CHARGE_END));

        assertThat(result.outcome()).isEqualTo(Outcome.FIX_ACCEPTED);
        assertEnded(result, EndReason.ADMIN_CLOSED, START.plusMinutes(90), null);
        assertThat(result.fee().feeRevision()).isEqualTo(2);
        assertThat(result.fee().feeAmount()).isZero();
        assertThat(result.fee().correctionCause()).isEqualTo("REPORT_NO_CHARGE");
        assertThat(rides.rental(id)).containsEntry("is_no_charge", true);
        assertThat(only("EV-RNT-02").get("isNoCharge").asBoolean()).isTrue();
        assertThat(fixture.row("SELECT * FROM rental_end_record"))
                .containsEntry("unused_fixed_on", Date.valueOf("2026-12-24"))
                .containsEntry("is_first_no_charge", false);
        assertThat(rides.usage()).containsEntry("usage_status", "IDLE").containsEntry("current_station_id", STATION);
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
    }

    // ---- A3. 종료 후 점검

    @Test
    @DisplayName("F-RNT-07 A3, R-RNT-14: 신고 시각에 끝내고 미회수(해제 실패)로 바꿔 종료 후 점검을 요청한다")
    void endsAndRequestsCheck() {
        String id = rides.ride(device);
        moveTo(START.plusMinutes(20));
        rides.send(device, rides.lockedElsewhere(2, id));
        report(tempUnlockFail("P1", id, START.plusMinutes(80)).build());
        moveTo(START.plusHours(2));
        rides.clearEvents();

        ResolveUserReportResult result = resolve(command("D1", Resolution.END_AND_CHECK));

        assertThat(result.outcome()).isEqualTo(Outcome.FIXED);
        assertEnded(result, EndReason.ADMIN_CLOSED, START.plusMinutes(80), null);
        assertThat(result.fee().feeAmount()).isEqualTo(800);
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.UNRECOVERED);
        assertThat(result.bike().unrecoveredReason()).isEqualTo("UNLOCK_FAIL");
        assertThat(rides.rental(id)).containsEntry("is_no_charge", false);
        JsonNode inspection = only("EV-RNT-10");
        assertThat(inspection.get("reasonType").asString()).isEqualTo("POST_RIDE_CHECK");
        assertThat(inspection.hasNonNull("basisId")).isFalse();
        assertThat(FieldSetup.lastHistory(fixture.jdbc())).containsEntry("cause_id", "D1");
    }

    @Test
    @DisplayName("F-RNT-07 A3, S3: 신고한 뒤에 풀었다가 다시 잠갔으면 그 잠금 시각에 끝낸다")
    void endsAtRelock() {
        String id = rides.ride(device);
        moveTo(START.plusMinutes(20));
        rides.send(device, rides.lockedElsewhere(2, id));
        report(tempUnlockFail("P1", id, START.plusMinutes(25)).build());
        moveTo(START.plusMinutes(40));
        rides.send(device, rides.unlocked(3, id));
        moveTo(START.plusMinutes(50));
        rides.send(device, rides.lockedElsewhere(4, id));

        ResolveUserReportResult result = resolve(command("D1", Resolution.END_AND_CHECK));

        assertEnded(result, EndReason.ADMIN_CLOSED, START.plusMinutes(50), null);
    }

    @Test
    @DisplayName("F-RNT-07 A3-3: 신고 뒤 도난 전환됐으면 요금만 정정하고 자전거와 점검은 그대로 둔다")
    void correctsTheftAsClosed() {
        String id = rides.ride(device);
        convertToTheft(id);
        report(tempUnlockFail("P1", id, START.plusMinutes(80)).build());
        rides.clearEvents();

        ResolveUserReportResult result = resolve(command("D1", Resolution.END_AND_CHECK));

        assertThat(result.outcome()).isEqualTo(Outcome.FIX_ACCEPTED);
        assertEnded(result, EndReason.ADMIN_CLOSED, START.plusMinutes(80), null);
        assertThat(result.fee().feeAmount()).isEqualTo(800);
        assertThat(result.fee().correctionCause()).isEqualTo("REPORT_END");
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.UNRECOVERED);
        assertThat(result.bike().unrecoveredReason()).isEqualTo("THEFT");
        assertThat(rides.payloads("EV-RNT-10")).isEmpty();
        assertThat(rides.payloads("EV-RNT-03")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-07 A3-3, D-RNT-84: 종료 시각이 도난 전환보다 앞이 아니면 신고만 닫고 대여, 요금, 자전거는 그대로 둔다")
    void keepsTheftWhenLockedAfterConversion() {
        String id = rides.ride(device);
        convertToTheft(id);
        report(tempUnlockFail("P1", id, START.plusMinutes(80)).build());
        rides.send(device, rides.lockedElsewhere(2, id));
        rides.clearEvents();

        ResolveUserReportResult result = resolve(command("D1", Resolution.END_AND_CHECK));

        assertThat(result.outcome()).isEqualTo(Outcome.FIXED);
        assertEnded(result, EndReason.THEFT_CONVERTED, CONVERTED_AT, null);
        assertThat(result.fee().feeRevision()).isOne();
        assertThat(result.fee().isFeeChanged()).isFalse();
        assertThat(result.bike().unrecoveredReason()).isEqualTo("THEFT");
        assertThat(rides.payloads("EV-RNT-02")).isEmpty();
        assertThat(rides.payloads("EV-RNT-10")).isEmpty();
    }

    // ---- A4. 보정 없이 종료

    @Test
    @DisplayName("F-RNT-07 A4: 신고를 닫고 도난 보류를 풀어 다시 도난 전환될 수 있게 한다")
    void closesWithoutFix() {
        String id = rides.ride(device);
        reportReturnFail(id, START);
        moveTo(CONVERTED_AT.plusMinutes(1));
        convertOverdueRentals.execute();
        assertThat(rides.rental(id)).containsEntry("status", "OVERDUE").containsEntry("is_theft_hold", true);

        ResolveUserReportResult result = resolve(command("D1", Resolution.NO_FIX));

        assertThat(result.outcome()).isEqualTo(Outcome.CLOSED);
        assertThat(result.reportStatus()).isEqualTo("CLOSED");
        assertThat(result.rental().status()).isEqualTo(RentalStatus.OVERDUE);
        assertThat(result.fee()).isNull();
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.RIDING);
        assertThat(rides.rental(id)).containsEntry("is_theft_hold", false);
        assertThat(row(fixture, "P1")).containsEntry("status", "CLOSED").containsEntry("resolution", "NO_FIX");

        convertOverdueRentals.execute();
        assertThat(rides.rental(id)).containsEntry("end_reason", "THEFT_CONVERTED");
    }

    @Test
    @DisplayName("F-RNT-07 E4: 이미 반납된 대여의 신고는 보정 없이 종료로 닫는다")
    void closesEndedRental() {
        String id = rides.ride(device);
        reportReturnFail(id, START);
        moveTo(START.plusMinutes(10));
        rides.send(device, rides.locked(2, id));

        ResolveUserReportResult result = resolve(command("D1", Resolution.NO_FIX));

        assertThat(result.outcome()).isEqualTo(Outcome.CLOSED);
        assertThat(result.rental().endReason()).isEqualTo(EndReason.RETURNED);
        assertThat(result.fee()).isNull();
    }

    // ---- 예외 흐름

    @Test
    @DisplayName("F-RNT-07 E1: 다른 결정으로 이미 처리된 신고면 받아들인 결정을 돌려주고 거절한다")
    void rejectsResolvedReport() {
        String id = rides.ride(device);
        reportReturnFail(id, START);
        resolve(returnFix("D1"));
        rides.clearEvents();

        ResolveUserReportResult result = resolve(command("D2", Resolution.END_AND_CHECK));

        assertThat(result)
                .isEqualTo(new ResolveUserReportResult(
                        "P1",
                        "D2",
                        Outcome.REJECTED,
                        RejectCode.ALREADY_RESOLVED,
                        "FIXED",
                        "D1",
                        "RETURN_FIX",
                        null,
                        null,
                        null,
                        null));
        assertThat(row(fixture, "P1")).containsEntry("decision_id", "D1");
        assertThat(rides.payloads("EV-RNT-02")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "RETURN_FAIL,NO_CHARGE_END",
        "RETURN_FAIL,END_AND_CHECK",
        "UNLOCK_FAIL,END_AND_CHECK",
        "TEMP_UNLOCK_FAIL,NO_CHARGE_END"
    })
    @DisplayName("F-RNT-07 E2: 신고 종류에 쓸 수 없는 처리 방식이면 지금 상태와 함께 거절하고 신고와 보류를 그대로 둔다")
    void rejectsWrongResolution(String kind, Resolution resolution) {
        String id = rides.ride(device);
        switch (kind) {
            case "RETURN_FAIL" -> reportReturnFail(id, START);
            case "UNLOCK_FAIL" -> report(unlockFail("P1", id, START).build());
            default -> report(tempUnlockFail("P1", id, START).build());
        }

        assertRejected(id, resolve(command("D1", resolution)), RejectCode.RESOLUTION_NOT_ALLOWED);
    }

    @Test
    @DisplayName("F-RNT-07 E2: 임시잠금이 안 풀린다는 신고의 반납 보정은 지금 잠겨 있으면 거절한다")
    void rejectsReturnFixOfLockedBike() {
        String id = rides.ride(device);
        rides.send(device, rides.lockedElsewhere(2, id));
        report(tempUnlockFail("P1", id, START).build());

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertRejected(id, result, RejectCode.RESOLUTION_NOT_ALLOWED);
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.TEMP_LOCKED);
    }

    @Test
    @DisplayName("F-RNT-07 E2: 임시잠금이 안 풀린다는 신고의 반납 보정은 도난 전환된 대여여도 거절한다")
    void rejectsReturnFixOfStolenBike() {
        String id = rides.ride(device);
        convertToTheft(id);
        report(tempUnlockFail("P1", id, START).build());

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.RESOLUTION_NOT_ALLOWED);
        assertThat(result.rental().endReason()).isEqualTo(EndReason.THEFT_CONVERTED);
        assertThat(result.reportStatus()).isEqualTo("RECEIVED");
    }

    @Test
    @DisplayName("F-RNT-07 E2: 신고한 뒤에 임시잠금을 풀고 탔으면 다시 잠갔어도 요금 없이 끝내지 않는다")
    void rejectsNoChargeAfterRide() {
        String id = rides.ride(device);
        report(unlockFail("P1", id, START).build());
        moveTo(START.plusMinutes(10));
        rides.send(device, rides.lockedElsewhere(2, id));
        moveTo(START.plusMinutes(20));
        rides.send(device, rides.unlocked(3, id));
        moveTo(START.plusMinutes(30));
        rides.send(device, rides.lockedElsewhere(4, id));

        assertRejected(id, resolve(command("D1", Resolution.NO_CHARGE_END)), RejectCode.RESOLUTION_NOT_ALLOWED);
    }

    @Test
    @DisplayName("F-RNT-07 E4: 반납으로 끝난 대여의 보정은 지금 상태와 함께 거절한다")
    void rejectsReturnedRental() {
        String id = rides.ride(device);
        reportReturnFail(id, START);
        moveTo(START.plusMinutes(10));
        rides.send(device, rides.locked(2, id));

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.RENTAL_ENDED);
        assertThat(result.reportStatus()).isEqualTo("RECEIVED");
        assertThat(result.rental().endReason()).isEqualTo(EndReason.RETURNED);
        assertThat(result.bike().currentStationId()).isEqualTo(RETURN_STATION);
        assertThat(fixture.count("rental_fee")).isOne();
    }

    @ParameterizedTest
    @EnumSource(
            value = EndReason.class,
            names = {"THEFT_REPORTED", "ADMIN_RETURN"})
    @DisplayName("F-RNT-07 E4: 대여자 도난 신고나 관리자 보정으로 끝난 대여의 보정도 거절한다")
    void rejectsEndedRental(EndReason endReason) {
        String id = rides.ride(device);
        reportReturnFail(id, START);
        if (endReason == EndReason.THEFT_REPORTED) {
            applyTheftReport.execute(theft("P2", id, START).build());
        } else {
            fixture.jdbc().sql("UPDATE rental SET is_theft_hold = false").update();
            rides.endByAdmin(id, START, 0);
        }

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.RENTAL_ENDED);
        assertThat(result.rental().endReason()).isEqualTo(endReason);
        assertThat(result.reportStatus()).isEqualTo("RECEIVED");
        assertThat(fixture.count("rental_fee")).isOne();
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {"-", "2026-12-24T09:40:00+09:00", "2026-12-24T09:25:00+09:00"})
    @DisplayName("F-RNT-07 E5, D-RNT-177: 신고한 뒤 다시 타는 중인데 마지막으로 풀린 뒤의 현장 확인 시각이 없으면 거절한다")
    void rejectsReturnFixWhileRiding(@Nullable OffsetDateTime checkedAt) {
        String id = rides.ride(device);
        reportThenRideAgain(id);

        ResolveUserReportResult result = resolve(builder("D1", Resolution.RETURN_FIX)
                .returnStationId(RETURN_STATION)
                .checkedAt(checkedAt)
                .build());

        assertRejected(id, result, RejectCode.RENTAL_IN_USE);
        assertThat(resolve(command("D2", Resolution.NO_FIX)).outcome()).isEqualTo(Outcome.CLOSED);
    }

    @Test
    @DisplayName("F-RNT-07 E5: 잠금 해제 실패 신고의 반납 보정은 풀린 시각과 상관없이 현장 확인 시각이 있어야 한다")
    void requiresSiteCheckForUnlockFailure() {
        String id = rides.ride(device);
        moveTo(START.plusMinutes(20));
        report(unlockFail("P1", id, START.plusMinutes(10)).build());

        assertRejected(id, resolve(returnFix("D1")), RejectCode.RENTAL_IN_USE);
        assertRejected(
                id,
                resolve(builder("D2", Resolution.RETURN_FIX)
                        .returnStationId(RETURN_STATION)
                        .checkedAt(START.plusMinutes(10))
                        .build()),
                RejectCode.RENTAL_IN_USE);
    }

    @Test
    @DisplayName("F-RNT-07 E5: 신고한 뒤에 임시잠금이 풀려 타는 중이면 종료 후 점검을 거절하고, 신고 전에 풀렸으면 받는다")
    void rejectsCheckWhileRiding() {
        String id = rides.ride(device);
        rides.send(device, rides.lockedElsewhere(2, id));
        moveTo(START.plusMinutes(10));
        rides.send(device, rides.unlocked(3, id));
        report(tempUnlockFail("P1", id, START.plusMinutes(5)).build());

        assertRejected(id, resolve(command("D1", Resolution.END_AND_CHECK)), RejectCode.RENTAL_IN_USE);

        fixture.jdbc()
                .sql("UPDATE user_report SET reported_at = ?")
                .param(START.plusMinutes(11))
                .update();
        assertEnded(
                resolve(command("D2", Resolution.END_AND_CHECK)), EndReason.ADMIN_CLOSED, START.plusMinutes(11), null);
    }

    @ParameterizedTest
    @EnumSource(
            value = Resolution.class,
            names = {"RETURN_FIX", "NO_CHARGE_END", "NO_FIX"})
    @DisplayName("F-RNT-07 E6: 대여 요청이 아직 해제 대기면 보정 없이 종료도 거절하고 자전거 상태만 답한다")
    void rejectsPendingRequest(Resolution resolution) {
        String id = rents.approve(device, USER);
        report(unlockFail("P1", id, START).build());

        ResolveUserReportResult result = resolve(builder("D1", resolution)
                .returnStationId(resolution == Resolution.RETURN_FIX ? RETURN_STATION : null)
                .build());

        assertThat(result.rejectCode()).isEqualTo(RejectCode.REQUEST_PENDING);
        assertThat(result.reportStatus()).isEqualTo("RECEIVED");
        assertThat(result.rental()).isNull();
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.RENT_PENDING);
        assertThat(row(fixture, "P1")).containsEntry("status", "RECEIVED");
    }

    @Test
    @DisplayName("F-RNT-07 E7: 실패로 끝난 대여 요청이면 보정은 거절하고 보정 없이 종료만 받는다")
    void rejectsFailedRequest() {
        String id = rents.approve(device, USER);
        rents.failByAdmin(id);
        report(unlockFail("P1", id, START).build());

        ResolveUserReportResult rejected = resolve(command("D1", Resolution.NO_CHARGE_END));
        ResolveUserReportResult closed = resolve(command("D2", Resolution.NO_FIX));

        assertThat(rejected.rejectCode()).isEqualTo(RejectCode.REQUEST_FAILED);
        assertThat(rejected.rental()).isNull();
        assertThat(rejected.bike().usageStatus()).isEqualTo(UsageStatus.IDLE);
        assertThat(closed.outcome()).isEqualTo(Outcome.CLOSED);
        assertThat(closed.rental()).isNull();
    }

    @Test
    @DisplayName("F-RNT-07 E8, D-RNT-106: 사본에 없는 대여소면 거절하고 station에 물으며, 사본에 들어온 뒤의 새 결정은 받는다")
    void rejectsUnknownStation() {
        String id = rides.ride(device);
        reportReturnFail(id, START);
        fixture.jdbc()
                .sql("DELETE FROM station_beacon_copy WHERE station_id = '001-S2'")
                .update();
        fixture.jdbc()
                .sql("DELETE FROM station_copy WHERE station_id = '001-S2'")
                .update();

        ResolveUserReportResult result = resolve(returnFix("D1"));

        assertThat(result)
                .isEqualTo(new ResolveUserReportResult(
                        "P1",
                        "D1",
                        Outcome.REJECTED,
                        RejectCode.STATION_NOT_FOUND,
                        "RECEIVED",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        assertThat(rides.rental(id)).containsEntry("is_theft_hold", true);
        verify(stations, timeout(5000)).getSnapshots(List.of(RETURN_STATION));

        rides.placeReturnStation(1, "OPERATING");
        assertThat(resolve(returnFix("D1")).rejectCode()).isEqualTo(RejectCode.STATION_NOT_FOUND);
        assertThat(resolve(returnFix("D2")).outcome()).isEqualTo(Outcome.FIXED);
    }

    @Test
    @DisplayName("F-RNT-07 E8: 다른 지자체의 대여소면 station에 묻지 않고 거절한다")
    void rejectsStationOfOtherTenant() {
        reportReturnFail(rides.ride(device), START);

        ResolveUserReportResult result = resolve(
                builder("D1", Resolution.RETURN_FIX).returnStationId("002-S1").build());

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATION_NOT_FOUND);
        verify(stations, after(300).never()).getSnapshots(any());
    }

    @Test
    @DisplayName("F-RNT-07 예외 흐름의 순서: 사유가 겹치면 대여소보다 대여 상태를 먼저 답한다")
    void answersFirstReason() {
        String id = rides.ride(device);
        reportThenRideAgain(id);

        ResolveUserReportResult result = resolve(
                builder("D1", Resolution.RETURN_FIX).returnStationId("001-S9").build());

        assertThat(result.rejectCode()).isEqualTo(RejectCode.RENTAL_IN_USE);
        verify(stations, after(300).never()).getSnapshots(any());
    }

    @Test
    @DisplayName("API-RNT-30, D-RNT-178: 같은 결정이 다시 오면 처리자가 달라도 처음 결과를 돌려주고, 내용이 다르면 받지 않는다")
    void returnsFirstResult() {
        String id = rides.ride(device);
        reportReturnFail(id, START);
        ResolveUserReportResult first = resolve(returnFix("D1"));

        ResolveUserReportResult again = resolve(builder("D1", Resolution.RETURN_FIX)
                .returnStationId(RETURN_STATION)
                .handlerId("ADMIN-2")
                .build());

        assertThat(again).usingRecursiveComparison().isEqualTo(first);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertError(command("D1", Resolution.NO_FIX), RentalErrorCode.RNT_REQUEST_CONFLICT);
    }

    @Test
    @DisplayName("API-RNT-30 404·400: 없는 신고이거나 현장 확인 시각이 지금보다 뒤면 결과를 남기지 않고 거절한다")
    void rejectsInvalidRequest() {
        reportReturnFail(rides.ride(device), START);

        assertError(resolution("D1", "NONE", Resolution.NO_FIX).build(), RentalErrorCode.RNT_REPORT_NOT_FOUND);
        assertError(
                builder("D1", Resolution.RETURN_FIX)
                        .returnStationId(RETURN_STATION)
                        .checkedAt(START.plusSeconds(1))
                        .build(),
                RentalErrorCode.RNT_INVALID_REQUEST);
        assertThat(resultCodes(fixture)).containsExactly("P1:APPLIED");
    }

    private ResolveUserReportResult resolve(ResolveUserReportCommand command) {
        return resolveUserReport.execute(command);
    }

    private static ResolveUserReportCommandBuilder builder(String decisionId, Resolution resolution) {
        return resolution(decisionId, "P1", resolution);
    }

    private static ResolveUserReportCommand command(String decisionId, Resolution resolution) {
        return builder(decisionId, resolution).build();
    }

    private static ResolveUserReportCommand returnFix(String decisionId) {
        return builder(decisionId, Resolution.RETURN_FIX)
                .returnStationId(RETURN_STATION)
                .build();
    }

    private void report(ApplyUnlockFailReportCommand command) {
        assertThat(applyUnlockFailReport.execute(command).isAccepted()).isTrue();
    }

    private void reportReturnFail(String id, OffsetDateTime reportedAt) {
        assertThat(applyReturnFailReport
                        .execute(returnFail("P1", id, reportedAt).build())
                        .isAccepted())
                .isTrue();
    }

    /** 09:20에 잠그고 09:30에 반납 확인 실패를 신고한 뒤 09:40에 풀어 타는 중이다. 지금은 10:00이다. */
    private void reportThenRideAgain(String id) {
        moveTo(START.plusMinutes(20));
        rides.send(device, rides.lockedElsewhere(2, id));
        reportReturnFail(id, START.plusMinutes(30));
        moveTo(START.plusMinutes(40));
        rides.send(device, rides.unlocked(3, id));
        moveTo(START.plusHours(1));
    }

    private void convertToTheft(String id) {
        moveTo(CONVERTED_AT.plusHours(1));
        rides.convertToTheft(id, CONVERTED_AT, 9_600);
    }

    private void moveTo(OffsetDateTime time) {
        clock.moveTo(time.toZonedDateTime());
    }

    private void assertRejected(String id, ResolveUserReportResult result, RejectCode rejectCode) {
        assertThat(result.outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(result.rejectCode()).isEqualTo(rejectCode);
        assertThat(result.reportStatus()).isEqualTo("RECEIVED");
        assertThat(result.rental().endReason()).isNull();
        assertThat(result.bike()).isNotNull();
        assertThat(result.fee()).isNull();
        assertThat(result.resolvedAt()).isNull();
        assertThat(rides.rental(id)).containsEntry("ended_at", null).containsEntry("is_theft_hold", true);
        assertThat(row(fixture, "P1")).containsEntry("status", "RECEIVED").containsEntry("decision_id", null);
    }

    private static void assertEnded(
            ResolveUserReportResult result, EndReason reason, OffsetDateTime endedAt, @Nullable String stationId) {
        assertThat(result.rental().status()).isEqualTo(RentalStatus.ENDED);
        assertThat(result.rental().endReason()).isEqualTo(reason);
        assertThat(result.rental().endedAt()).isAtSameInstantAs(endedAt);
        assertThat(result.rental().returnStationId()).isEqualTo(stationId);
    }

    private void assertError(ResolveUserReportCommand command, RentalErrorCode errorCode) {
        assertThatThrownBy(() -> resolve(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(errorCode));
    }

    private int stock(String stationId) {
        return fixture.jdbc()
                .sql("SELECT available_count FROM station_stock WHERE station_id = ?")
                .param(stationId)
                .query(Integer.class)
                .single();
    }

    private JsonNode only(String eventType) {
        assertThat(rides.payloads(eventType)).hasSize(1);
        return rides.payloads(eventType).getFirst();
    }
}
