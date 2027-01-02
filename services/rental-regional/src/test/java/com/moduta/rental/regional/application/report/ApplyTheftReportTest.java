package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.report.UserReports.resultCodes;
import static com.moduta.rental.regional.application.report.UserReports.theft;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportResult;
import com.moduta.rental.regional.application.ride.RideScenario;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 09:00에 빌려 10:00까지 반납해야 하는 자전거를 10:30에 도난당했다고 신고한다. */
@RentTest
class ApplyTheftReportTest {

    private static final OffsetDateTime REPORTED_AT = START.plusMinutes(90);
    private static final OffsetDateTime CONVERTED_AT = START.plusHours(5);

    @Autowired
    ApplyTheftReport applyTheftReport;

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
        clock.advance(Duration.ofMinutes(100));
    }

    @Test
    @DisplayName("F-RNT-21 제공 범위, D-RNT-24: 신고 시각에 대여를 끝내고 자전거를 미회수(도난)로 바꿔 점검을 요청한다")
    void endsRental() {
        ApplyTheftReportResult result =
                applyTheftReport.execute(theft("P1", id, REPORTED_AT).build());

        assertThat(result.rejectCode()).isNull();
        assertThat(result.isCorrection()).isFalse();
        assertThat(result.rental().status()).isEqualTo(RentalStatus.ENDED);
        assertThat(result.rental().endReason()).isEqualTo(EndReason.THEFT_REPORTED);
        assertThat(result.rental().endedAt()).isAtSameInstantAs(REPORTED_AT);
        assertThat(result.fee().feeRevision()).isOne();
        assertThat(result.fee().feeAmount()).isEqualTo(1_200);
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.UNRECOVERED);
        assertThat(result.bike().unrecoveredReason()).isEqualTo("THEFT");
        assertThat(rides.rental(id)).containsEntry("return_station_id", null).containsEntry("is_no_charge", false);
        assertThat(rides.usage()).containsEntry("usage_status", "UNRECOVERED").containsEntry("rental_id", null);
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "RIDING")
                .containsEntry("to_status", "UNRECOVERED")
                .containsEntry("to_reason", "THEFT")
                .containsEntry("cause_type", "THEFT_REPORTED")
                .containsEntry("cause_id", "P1");
        JsonNode inspection = only("EV-RNT-10");
        assertThat(inspection.get("reasonType").asString()).isEqualTo("UNRECOVERED");
        assertThat(inspection.get("action").asString()).isEqualTo("SET");
        assertThat(inspection.get("basisId").asString()).isEqualTo(id);
        assertThat(only("EV-RNT-03").get("endReason").asString()).isEqualTo("THEFT_REPORTED");
        assertThat(only("EV-RNT-02").get("amount").asInt()).isEqualTo(1_200);
        assertThat(rides.payloads("EV-RNT-11")).hasSize(1);
        // 이 신고는 처리할 것이 없어 이용자 신고로 남기지 않는다
        assertThat(fixture.count("user_report")).isZero();
        assertThat(resultCodes(fixture)).containsExactly("P1:APPLIED");
    }

    @Test
    @DisplayName("F-RNT-21 제공 범위: 임시잠금해 둔 사이 도난당했어도 끝낸다")
    void endsTemporarilyLockedRental() {
        rides.send(device, rides.lockedElsewhere(2, id));

        applyTheftReport.execute(theft("P1", id, REPORTED_AT).build());

        assertThat(rides.rental(id)).containsEntry("end_reason", "THEFT_REPORTED");
        assertThat(rides.usage()).containsEntry("usage_status", "UNRECOVERED");
    }

    @Test
    @DisplayName("F-RNT-21, D-RNT-183: 신고 시각이 대여 시작보다 이르면 시작한 시각에 끝낸다")
    void endsAtStartWhenReportedEarlier() {
        ApplyTheftReportResult result =
                applyTheftReport.execute(theft("P1", id, START.minusSeconds(3)).build());

        assertThat(result.rental().endedAt()).isAtSameInstantAs(START);
        assertThat(result.fee().feeAmount()).isZero();
    }

    @Test
    @DisplayName("API-RNT-31 fee: 고정한 요금 항목이 없으면 요금은 미확정으로 비워 답한다")
    void answersWithoutFee() {
        fixture.jdbc().sql("""
                        UPDATE rental SET policy_version = NULL, charge_unit_minutes = NULL, unit_fee = NULL,
                            grace_minutes = NULL, fee_cap = NULL, theft_hours = NULL
                        """).update();

        ApplyTheftReportResult result =
                applyTheftReport.execute(theft("P1", id, REPORTED_AT).build());

        assertThat(result.fee()).isNull();
        assertThat(result.rental().endReason()).isEqualTo(EndReason.THEFT_REPORTED);
        assertThat(rides.anomalies()).containsExactly("NO_FEE_ITEMS");
    }

    @Test
    @DisplayName("F-RNT-21 E1: 이미 끝난 대여나 도난 전환 뒤의 신고면 거절하고 현재 상태를 답한다")
    void rejectsEndedRental() {
        clock.moveTo(CONVERTED_AT.plusHours(1).toZonedDateTime());
        rides.convertToTheft(id, CONVERTED_AT, 9_600);

        ApplyTheftReportResult result =
                applyTheftReport.execute(theft("P1", id, CONVERTED_AT).build());

        assertThat(result.rejectCode()).isEqualTo(RejectCode.RENTAL_ENDED);
        assertThat(result.rental().endReason()).isEqualTo(EndReason.THEFT_CONVERTED);
        assertThat(result.fee().feeAmount()).isEqualTo(9_600);
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.UNRECOVERED);
        assertThat(rides.payloads("EV-RNT-02")).isEmpty();
        assertThat(resultCodes(fixture)).containsExactly("P1:RENTAL_ENDED");
    }

    @Test
    @DisplayName("F-RNT-21 E1: 반납한 대여의 신고는 반납보다 먼저 한 것이어도 거절한다")
    void rejectsReturnedRental() {
        rides.send(device, rides.locked(2, id));

        ApplyTheftReportResult result =
                applyTheftReport.execute(theft("P1", id, REPORTED_AT).build());

        assertThat(result.rejectCode()).isEqualTo(RejectCode.RENTAL_ENDED);
        assertThat(result.rental().endReason()).isEqualTo(EndReason.RETURNED);
        assertThat(result.bike().usageStatus()).isEqualTo(UsageStatus.IDLE);
    }

    @Test
    @DisplayName("F-RNT-21 E2, D-RNT-234: 같은 신고가 다시 오면 처음 결과를 돌려주고, 내용이 다르면 받지 않는다")
    void returnsFirstResult() {
        ApplyTheftReportResult first =
                applyTheftReport.execute(theft("P1", id, REPORTED_AT).build());

        ApplyTheftReportResult again = applyTheftReport.execute(
                theft("P1", id, REPORTED_AT).reporterId(OTHER_USER).build());

        assertThat(again).usingRecursiveComparison().isEqualTo(first);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertThatThrownBy(() -> applyTheftReport.execute(
                        theft("P1", id, REPORTED_AT.plusSeconds(1)).build()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }

    @Test
    @DisplayName("F-RNT-21 E3: 신고자가 대여자가 아니면 반영하지 않는다")
    void rejectsOtherUser() {
        ApplyTheftReportResult result = applyTheftReport.execute(
                theft("P1", id, REPORTED_AT).reporterId(OTHER_USER).build());

        assertThat(result.rejectCode()).isEqualTo(RejectCode.NOT_OWNER);
        assertThat(rides.rental(id)).containsEntry("status", "RIDING");
        assertThat(rides.usage()).containsEntry("usage_status", "RIDING");
    }

    @Test
    @DisplayName("F-RNT-21 E4, D-RNT-114: 신고한 뒤에 도난 전환됐으면 신고 시각으로 바꾸고 요금만 줄인다")
    void correctsTheft() {
        clock.moveTo(CONVERTED_AT.plusHours(1).toZonedDateTime());
        rides.convertToTheft(id, CONVERTED_AT, 9_600);

        ApplyTheftReportResult result =
                applyTheftReport.execute(theft("P1", id, REPORTED_AT).build());

        assertThat(result.isCorrection()).isTrue();
        assertThat(result.rental().endReason()).isEqualTo(EndReason.THEFT_REPORTED);
        assertThat(result.rental().endedAt()).isAtSameInstantAs(REPORTED_AT);
        assertThat(result.fee().feeRevision()).isEqualTo(2);
        assertThat(result.fee().feeAmount()).isEqualTo(1_200);
        assertThat(fixture.texts("SELECT correction_cause FROM rental_fee WHERE revision = 2"))
                .containsExactly("REPORT_END");
        // 자전거와 점검은 도난 전환할 때 이미 바꿨다
        assertThat(rides.usage()).containsEntry("usage_status", "UNRECOVERED");
        assertThat(rides.payloads("EV-RNT-10")).isEmpty();
        assertThat(rides.payloads("EV-RNT-11")).isEmpty();
    }

    @Test
    @DisplayName("API-RNT-31: 이 지자체에 없는 대여면 상태를 비워 거절한다")
    void rejectsUnknownRental() {
        assertThat(applyTheftReport.execute(theft("P1", "001-NONE", REPORTED_AT).build()))
                .isEqualTo(new ApplyTheftReportResult("P1", false, RejectCode.TARGET_NOT_FOUND, null, null, null));
        assertThat(rides.usage()).containsEntry("bike_no", BIKE).containsEntry("usage_status", "RIDING");
    }

    private JsonNode only(String eventType) {
        assertThat(rides.payloads(eventType)).hasSize(1);
        return rides.payloads(eventType).getFirst();
    }
}
