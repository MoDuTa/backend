package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.report.UserReports.resultCodes;
import static com.moduta.rental.regional.application.report.UserReports.returnFail;
import static com.moduta.rental.regional.application.report.UserReports.row;
import static com.moduta.rental.regional.application.report.UserReports.sessionEnd;
import static com.moduta.rental.regional.application.report.UserReports.sessionEnded;
import static com.moduta.rental.regional.application.report.UserReports.tempUnlockFail;
import static com.moduta.rental.regional.application.ride.RideScenario.RETURN_STATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.report.dto.ApplyReturnFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult.Outcome;
import com.moduta.rental.regional.application.ride.RideScenario;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 09:00에 빌려 09:30에 S2에 잠갔지만 반납이 확인되지 않아 신고한다. */
@RentTest
class ApplyReturnFailReportTest {

    private static final OffsetDateTime REPORTED_AT = START.plusMinutes(30);
    private static final String UNKNOWN_STATION = "001-S9";

    @Autowired
    ApplyReturnFailReport applyReturnFailReport;

    @Autowired
    ApplyUnlockFailReport applyUnlockFailReport;

    @Autowired
    StationPort stations;

    @Autowired
    CentralSlotPort slots;

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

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
        clock.advance(Duration.ofMinutes(30));
    }

    @Test
    @DisplayName("F-RNT-06 기본 흐름: 잠근 대여소와 함께 접수하고 도난 보류를 건다. 대여는 끝내지 않는다")
    void holdsTheft() {
        ReportIntakeResult result = applyReturnFailReport.execute(returnFail("P1", id, REPORTED_AT)
                .lockedStationId(RETURN_STATION)
                .content("반납이 안 돼요")
                .build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult("P1", Outcome.THEFT_HOLD, null, null, BIKE, true, false, true));
        assertThat(rides.rental(id)).containsEntry("status", "RIDING").containsEntry("is_theft_hold", true);
        assertThat(rides.usage()).containsEntry("usage_status", "RIDING");
        assertThat(row(fixture, "P1"))
                .containsEntry("report_type", "RETURN_FAIL")
                .containsEntry("target_type", "RENTAL")
                .containsEntry("target_id", id)
                .containsEntry("locked_station_id", RETURN_STATION)
                .containsEntry("content", "반납이 안 돼요")
                .containsEntry("is_theft_hold", true)
                .containsEntry("status", "RECEIVED");
        assertThat(row(fixture, "P1").get("latitude")).hasToString("37.5665000");
        assertThat(resultCodes(fixture)).containsExactly("P1:APPLIED");
        verify(stations, never()).getSnapshots(any());
    }

    @Test
    @DisplayName("F-RNT-06 5단계: 세션 종료 증거가 있으면 담긴 사건을 남긴다")
    void recordsSessionEnd() {
        SignedText evidence = sessionEnd(rents, device, id, sessionEnded(rents, 2, id));

        applyReturnFailReport.execute(
                returnFail("P1", id, REPORTED_AT).sessionEndEvidence(evidence).build());

        assertThat(rides.handlings()).containsExactly("SESSION_END:RECORDED");
        assertThat(rides.rental(id)).containsEntry("is_theft_hold", true);
    }

    @Test
    @DisplayName("F-RNT-06 5단계, ERD 3.21: 증거에 담긴 잠금으로 반납이 인정돼도 신고를 먼저 접수하고 처음 답은 바꾸지 않는다")
    void intakesBeforeReturnByEvidence() {
        TestEvent locked = rides.locked(2, id);
        SignedText evidence = sessionEnd(rents, device, id, locked, sessionEnded(rents, 3, id));
        ApplyReturnFailReportCommand command =
                returnFail("P1", id, REPORTED_AT).sessionEndEvidence(evidence).build();

        ReportIntakeResult result = applyReturnFailReport.execute(command);

        assertThat(result.outcome()).isEqualTo(Outcome.THEFT_HOLD);
        assertThat(rides.rental(id)).containsEntry("status", "ENDED").containsEntry("end_reason", "RETURNED");
        assertThat(row(fixture, "P1")).containsEntry("status", "RECEIVED");
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);

        assertThat(applyReturnFailReport.execute(command)).isEqualTo(result);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-06 5단계, D-RNT-191: 증거에 섞인 다른 요청의 열림 때문에 중앙의 답을 받고 다시 훑어도 신고는 한 번만 접수한다")
    void intakesOnceWhenEvidenceIsReadAgain() {
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, START.plusHours(5), 9_600);
        // 찾은 자전거를 다른 이용자가 빌리다가 자리를 비운 요청
        fixture.jdbc().sql("DELETE FROM usage_restriction").update();
        fixture.jdbc()
                .sql(
                        "UPDATE bike_usage SET unrecovered_reason = NULL, usage_status = 'IDLE', current_station_id = '001-S1'")
                .update();
        String other = rents.approve(device, OTHER_USER);
        rents.releaseByReport(other);
        SignedText evidence = sessionEnd(
                rents, device, id, sessionEnded(rents, 2, id), rents.opened(3, other, RentScenario.nonce(1)));

        ReportIntakeResult result = applyReturnFailReport.execute(
                returnFail("P1", id, REPORTED_AT).sessionEndEvidence(evidence).build());

        verify(slots).reoccupy(OTHER_USER, other, 2);
        assertThat(result.outcome()).isEqualTo(Outcome.RECEIVED_ONLY);
        assertThat(resultCodes(fixture)).containsExactly("P1:APPLIED");
        assertThat(fixture.count("user_report")).isOne();
        assertThat(rides.handlings()).contains("SESSION_END:RECORDED");
        assertThat(rides.rental(other)).containsEntry("status", "RIDING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"BASE64", "SIGNATURE", "JSON", "EMPTY", "PURPOSE", "OTHER_RENTAL"})
    @DisplayName("API-RNT-29 sessionEndEvidence: 형식이나 서명이 틀렸거나 이 대여의 것이 아닌 증거는 버리고 신고는 접수한다")
    void dropsInvalidEvidence(String kind) {
        SignedText valid = sessionEnd(rents, device, id, sessionEnded(rents, 2, id));
        SignedText evidence = switch (kind) {
            case "BASE64" -> new SignedText("%%%", valid.signature());
            case "SIGNATURE" -> sessionEnd(rents, TestDevice.on(BIKE), id, sessionEnded(rents, 2, id));
            case "JSON" -> new SignedText("eyI=", valid.signature());
            case "EMPTY" -> new SignedText("", "");
            case "PURPOSE" -> rents.response(device, id, 1, RentScenario.nonce(1));
            default -> sessionEnd(rents, device, id, sessionEnded(rents, 2, "001-NONE"));
        };

        ReportIntakeResult result = applyReturnFailReport.execute(
                returnFail("P1", id, REPORTED_AT).sessionEndEvidence(evidence).build());

        assertThat(result.outcome()).isEqualTo(Outcome.THEFT_HOLD);
        assertThat(fixture.count("device_event WHERE event_type = 'SESSION_END'"))
                .isZero();
    }

    @Test
    @DisplayName("F-RNT-06 6단계, D-RNT-106: 잠근 대여소가 사본에 없어도 접수하고, 그 대여소 하나를 station에 묻는다")
    void asksUnknownStation() {
        ReportIntakeResult result = applyReturnFailReport.execute(returnFail("P1", id, REPORTED_AT)
                .lockedStationId(UNKNOWN_STATION)
                .build());

        assertThat(result.outcome()).isEqualTo(Outcome.THEFT_HOLD);
        assertThat(row(fixture, "P1")).containsEntry("locked_station_id", UNKNOWN_STATION);
        verify(stations, timeout(5000)).getSnapshots(List.of(UNKNOWN_STATION));
    }

    @Test
    @DisplayName("API-RNT-29: 거절했으면 잠근 대여소를 station에 묻지 않는다")
    void doesNotAskWhenRejected() {
        applyReturnFailReport.execute(returnFail("P1", id, REPORTED_AT)
                .reporterId(OTHER_USER)
                .lockedStationId(UNKNOWN_STATION)
                .build());

        verify(stations, after(300).never()).getSnapshots(any());
    }

    @Test
    @DisplayName("API-RNT-29 400: 잠근 대여소가 다른 지자체의 번호면 받지 않는다")
    void rejectsStationOfOtherTenant() {
        assertThatThrownBy(() -> applyReturnFailReport.execute(returnFail("P1", id, REPORTED_AT)
                        .lockedStationId("002-S1")
                        .build()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST));

        assertThat(fixture.count("user_report")).isZero();
        assertThat(fixture.count("external_request")).isZero();
    }

    @Test
    @DisplayName("F-RNT-06 A1, D-RNT-235: 도난 전환된 대여면 보류 없이 접수하고 증거를 남기며, 전환 전에 한 신고인지 답한다")
    void receivesAfterTheft() {
        OffsetDateTime convertedAt = START.plusHours(5);
        SignedText evidence = sessionEnd(rents, device, id, sessionEnded(rents, 2, id));
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, convertedAt, 9_600);

        ReportIntakeResult result = applyReturnFailReport.execute(returnFail("P1", id, convertedAt.plusHours(1))
                .sessionEndEvidence(evidence)
                .lockedStationId(UNKNOWN_STATION)
                .build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult("P1", Outcome.RECEIVED_ONLY, null, null, BIKE, false, false, false));
        assertThat(rides.rental(id))
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("is_theft_hold", false);
        assertThat(rides.handlings()).containsExactly("SESSION_END:RECORDED");
        verify(stations, timeout(5000)).getSnapshots(List.of(UNKNOWN_STATION));
    }

    @Test
    @DisplayName("F-RNT-06 A1, D-RNT-235: 전환 전에 한 신고가 늦게 오면 신고할 때 대여 중이었다고 답한다")
    void answersRidingBeforeTheft() {
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, START.plusHours(5), 9_600);

        ReportIntakeResult result = applyReturnFailReport.execute(
                returnFail("P1", id, START.plusHours(5).minusSeconds(1)).build());

        assertThat(result.outcome()).isEqualTo(Outcome.RECEIVED_ONLY);
        assertThat(result.isRidingAtReport()).isTrue();
    }

    @Test
    @DisplayName("F-RNT-06 E1: 같은 대여에 처리 전 신고가 있으면 종류가 달라도 기존 신고 번호를 돌려준다")
    void returnsExistingReport() {
        applyUnlockFailReport.execute(tempUnlockFail("P1", id, REPORTED_AT).build());

        ReportIntakeResult result = applyReturnFailReport.execute(returnFail("P2", id, REPORTED_AT)
                .lockedStationId(UNKNOWN_STATION)
                .build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult("P2", Outcome.ALREADY_PENDING, null, "P1", BIKE, true, false, true));
        assertThat(fixture.count("user_report")).isOne();
        verify(stations, after(300).never()).getSnapshots(any());
    }

    @Test
    @DisplayName("F-RNT-06 E2: 도난 전환 뒤 7일까지 접수하고, 넘긴 신고는 거절한다")
    void rejectsExpiredReport() {
        OffsetDateTime convertedAt = START.plusHours(5);
        clock.advance(Duration.ofDays(8));
        rides.convertToTheft(id, convertedAt, 9_600);

        ReportIntakeResult expired = applyReturnFailReport.execute(
                returnFail("P1", id, convertedAt.plusDays(7).plusSeconds(1)).build());
        ReportIntakeResult last = applyReturnFailReport.execute(
                returnFail("P2", id, convertedAt.plusDays(7)).build());

        assertThat(expired.rejectCode()).isEqualTo(RejectCode.REPORT_PERIOD_EXPIRED);
        assertThat(last.outcome()).isEqualTo(Outcome.RECEIVED_ONLY);
    }

    @Test
    @DisplayName("F-RNT-06 E3: 반납이나 관리자 보정으로 끝난 대여면 거절하고 증거도 남기지 않는다")
    void rejectsEndedRental() {
        SignedText evidence = sessionEnd(rents, device, id, sessionEnded(rents, 2, id));
        rides.endByAdmin(id, START.plusMinutes(20), 0);

        ReportIntakeResult result = applyReturnFailReport.execute(
                returnFail("P1", id, REPORTED_AT).sessionEndEvidence(evidence).build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult(
                        "P1", Outcome.REJECTED, RejectCode.RENTAL_ENDED, null, BIKE, false, false, false));
        assertThat(rides.handlings()).isEmpty();
        assertThat(fixture.count("user_report")).isZero();
    }

    @Test
    @DisplayName("F-RNT-06 E4: 신고자가 이용자가 아니면 거절한다")
    void rejectsOtherUser() {
        ReportIntakeResult result = applyReturnFailReport.execute(
                returnFail("P1", id, REPORTED_AT).reporterId(OTHER_USER).build());

        assertThat(result.rejectCode()).isEqualTo(RejectCode.NOT_OWNER);
        assertThat(rides.rental(id)).containsEntry("is_theft_hold", false);
    }

    @Test
    @DisplayName("API-RNT-29: 이 지자체에 없는 대여면 증거가 있어도 거절만 한다")
    void rejectsUnknownRental() {
        SignedText evidence = sessionEnd(rents, device, id, sessionEnded(rents, 2, id));

        ReportIntakeResult result = applyReturnFailReport.execute(returnFail("P1", "001-NONE", REPORTED_AT)
                .sessionEndEvidence(evidence)
                .build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult(
                        "P1", Outcome.REJECTED, RejectCode.TARGET_NOT_FOUND, null, null, false, false, false));
        assertThat(rides.handlings()).isEmpty();
    }

    @Test
    @DisplayName("API-RNT-29 409, D-RNT-234: 같은 신고 번호로 다른 대여소나 다른 종류의 신고가 오면 받지 않는다")
    void rejectsChangedContent() {
        applyReturnFailReport.execute(returnFail("P1", id, REPORTED_AT)
                .lockedStationId(RETURN_STATION)
                .build());

        assertConflict(() ->
                applyReturnFailReport.execute(returnFail("P1", id, REPORTED_AT).build()));
        assertConflict(() -> applyUnlockFailReport.execute(
                tempUnlockFail("P1", id, REPORTED_AT).build()));
        assertThat(row(fixture, "P1")).containsEntry("report_type", "RETURN_FAIL");
    }

    private static void assertConflict(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }
}
