package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static com.moduta.rental.regional.application.report.UserReports.resultCodes;
import static com.moduta.rental.regional.application.report.UserReports.row;
import static com.moduta.rental.regional.application.report.UserReports.tempUnlockFail;
import static com.moduta.rental.regional.application.report.UserReports.unlockFail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.rent.DecideRentRequest;
import com.moduta.rental.regional.application.rent.ReissuePermitToken;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand;
import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult.Outcome;
import com.moduta.rental.regional.application.ride.RideScenario;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 09:00에 빌리고 09:02에 신고한다. */
@RentTest
class ApplyUnlockFailReportTest {

    private static final OffsetDateTime REPORTED_AT = START.plusMinutes(2);

    @Autowired
    ApplyUnlockFailReport applyUnlockFailReport;

    @Autowired
    DecideRentRequest decideRentRequest;

    @Autowired
    ReissuePermitToken reissuePermitToken;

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

    @Test
    @DisplayName("F-RNT-05 기본 흐름: 해제 대기 중이면 자전거와 요청은 그대로 두고 이용자 자리만 비운다")
    void releasesSlot() {
        String id = rents.approve(device, USER);
        rides.clearEvents();
        clock.advance(Duration.ofMinutes(3));

        ReportIntakeResult result = applyUnlockFailReport.execute(unlockFail("P1", id, REPORTED_AT)
                .content("안 열려요")
                .position(new Position(new BigDecimal("37.5665"), new BigDecimal("126.978")))
                .build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult("P1", Outcome.SLOT_RELEASED, null, null, BIKE, false, false, false));
        assertThat(rents.request(id))
                .containsEntry("status", "PENDING_UNLOCK")
                .containsEntry("is_released_by_report", true);
        assertThat(rides.usage()).containsEntry("usage_status", "RENT_PENDING").containsEntry("rent_request_id", id);
        JsonNode released = rides.payloads("EV-RNT-11").getFirst();
        assertThat(released.get("releaseReason").asString()).isEqualTo("REPORT_RELEASED");
        assertThat(released.get("rentRequestId").asString()).isEqualTo(id);
        assertThat(row(fixture, "P1"))
                .containsEntry("report_type", "UNLOCK_FAIL")
                .containsEntry("target_type", "RENT_REQUEST")
                .containsEntry("target_id", id)
                .containsEntry("user_id", USER)
                .containsEntry("content", "안 열려요")
                .containsEntry("is_slot_released", true)
                .containsEntry("is_theft_hold", false)
                .containsEntry("status", "RECEIVED");
        assertThat(resultCodes(fixture)).containsExactly("P1:APPLIED");
    }

    @Test
    @DisplayName("F-RNT-05 3단계: 신고로 자리를 비운 대여 요청에는 허가값을 더 주지 않는다")
    void stopsIssuingPermits() {
        String id = rents.approve(device, USER);
        reissuePermitToken.execute(USER, id);
        applyUnlockFailReport.execute(unlockFail("P1", id, START).build());

        assertThatThrownBy(() -> rents.approve(USER, id, rents.response(device, id, 2, nonce(2))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_ATTEMPT_CLOSED));
    }

    @Test
    @DisplayName("F-RNT-05 3단계, D-RNT-247: 자리를 비운 뒤 늦은 열림 증거로 대여가 확정되면 도난 보류를 건다")
    void holdsTheftWhenConfirmedAfterReport() {
        String id = rents.approve(device, USER);
        applyUnlockFailReport.execute(unlockFail("P1", id, START).build());

        rides.send(device, rents.opened(1, id, nonce(1)));

        assertThat(rides.rental(id)).containsEntry("status", "RIDING").containsEntry("is_theft_hold", true);
        assertThat(row(fixture, "P1")).containsEntry("is_theft_hold", true).containsEntry("is_slot_released", true);
    }

    @Test
    @DisplayName("F-RNT-08, D-RNT-247: 신고한 요청을 관리자가 대여로 확정해도 도난 보류를 건다")
    void holdsTheftWhenConfirmedByAdmin() {
        String id = rents.approve(device, USER);
        applyUnlockFailReport.execute(unlockFail("P1", id, START).build());
        rents.escalate(id);

        decideRentRequest.execute(DecideRentRequestCommand.builder()
                .rentRequestId(id)
                .decision(DecideRentRequestCommand.Decision.CONFIRM)
                .memo("현장 확인")
                .adminId("ADMIN-1")
                .isCentralMaster(false)
                .build());

        assertThat(rides.rental(id)).containsEntry("status", "RIDING").containsEntry("is_theft_hold", true);
        assertThat(row(fixture, "P1")).containsEntry("is_theft_hold", true);
    }

    @Test
    @DisplayName("F-RNT-05 A1: 대여 확정된 대여 요청이면 도난 보류를 걸고 대여는 계속된다")
    void holdsTheftOfConfirmedRequest() {
        String id = rides.ride(device);

        ReportIntakeResult result =
                applyUnlockFailReport.execute(unlockFail("P1", id, REPORTED_AT).build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult("P1", Outcome.THEFT_HOLD, null, null, BIKE, true, false, true));
        assertThat(rides.rental(id)).containsEntry("status", "RIDING").containsEntry("is_theft_hold", true);
        assertThat(row(fixture, "P1")).containsEntry("is_theft_hold", true).containsEntry("is_slot_released", false);
        assertThat(rides.payloads("EV-RNT-11")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-05 A1: 임시잠금이 풀리지 않는다는 신고면 도난 보류를 건다")
    void holdsTheftOfTemporaryLock() {
        String id = rides.ride(device);
        rides.send(device, rides.lockedElsewhere(2, id));

        ReportIntakeResult result = applyUnlockFailReport.execute(
                tempUnlockFail("P1", id, REPORTED_AT).build());

        assertThat(result.outcome()).isEqualTo(Outcome.THEFT_HOLD);
        assertThat(rides.rental(id)).containsEntry("is_theft_hold", true);
        assertThat(rides.usage()).containsEntry("usage_status", "TEMP_LOCKED");
        assertThat(row(fixture, "P1")).containsEntry("target_type", "RENTAL").containsEntry("target_id", id);
    }

    @Test
    @DisplayName("F-RNT-05 A2, D-RNT-247: 실패로 끝난 대여 요청이면 신고만 접수하고, 늦게 확정되면 도난 보류를 건다")
    void receivesFailedRequest() {
        String id = rents.approve(device, USER);
        rents.failByAdmin(id);
        rides.clearEvents();

        ReportIntakeResult result =
                applyUnlockFailReport.execute(unlockFail("P1", id, REPORTED_AT).build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult("P1", Outcome.RECEIVED_ONLY, null, null, BIKE, false, false, false));
        assertThat(rides.payloads("EV-RNT-11")).isEmpty();
        assertThat(rents.request(id)).containsEntry("status", "FAILED").containsEntry("is_released_by_report", false);

        rides.send(device, rents.opened(1, id, nonce(1)));

        assertThat(rides.rental(id)).containsEntry("is_theft_hold", true);
        assertThat(row(fixture, "P1")).containsEntry("is_theft_hold", true);
    }

    @Test
    @DisplayName("F-RNT-05 A3, R-RNT-11: 24시간에 세 번 자리를 비웠으면 신고만 접수하고 자리는 두며, 24시간이 지난 것은 세지 않는다")
    void limitsSlotReleases() {
        String id = rents.approve(device, USER);
        rides.clearEvents();
        addRelease("OLD-1", USER, REPORTED_AT.minusHours(24));
        addRelease("OLD-2", USER, REPORTED_AT.minusHours(24).plusSeconds(1));
        addRelease("OLD-3", USER, REPORTED_AT.minusHours(1));
        addRelease("OTHER", OTHER_USER, REPORTED_AT.minusHours(1));
        addRelease("OLD-4", USER, REPORTED_AT.minusMinutes(30));

        ReportIntakeResult result =
                applyUnlockFailReport.execute(unlockFail("P1", id, REPORTED_AT).build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult("P1", Outcome.RECEIVED_ONLY, null, null, BIKE, false, true, false));
        assertThat(rents.request(id)).containsEntry("is_released_by_report", false);
        assertThat(rides.payloads("EV-RNT-11")).isEmpty();
        assertThat(row(fixture, "P1")).containsEntry("is_slot_released", false);
    }

    @Test
    @DisplayName("F-RNT-05 A3, R-RNT-11: 최근 24시간에 비운 것이 두 번이면 세 번째는 비운다")
    void releasesThirdSlot() {
        String id = rents.approve(device, USER);
        addRelease("OLD-1", USER, REPORTED_AT.minusHours(24));
        addRelease("OLD-2", USER, REPORTED_AT.minusHours(2));
        addRelease("OLD-3", USER, REPORTED_AT.minusHours(1));

        assertThat(applyUnlockFailReport
                        .execute(unlockFail("P1", id, REPORTED_AT).build())
                        .outcome())
                .isEqualTo(Outcome.SLOT_RELEASED);
    }

    @Test
    @DisplayName("F-RNT-05 E1: 같은 대상에 처리 전 신고가 있으면 반영하지 않고 기존 신고 번호를 돌려준다")
    void returnsExistingReport() {
        String id = rides.ride(device);
        applyUnlockFailReport.execute(unlockFail("P1", id, REPORTED_AT).build());

        ReportIntakeResult result = applyUnlockFailReport.execute(
                tempUnlockFail("P2", id, REPORTED_AT.plusMinutes(1)).build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult("P2", Outcome.ALREADY_PENDING, null, "P1", BIKE, true, false, true));
        assertThat(fixture.count("user_report")).isOne();
        assertThat(resultCodes(fixture)).containsExactly("P1:APPLIED", "P2:ALREADY_PENDING");
    }

    @Test
    @DisplayName("F-RNT-05 E2, D-RNT-78: 마지막 허가값 발급 뒤 24시간이 지난 신고는 거절한다")
    void rejectsExpiredReport() {
        String id = rents.approve(device, USER);
        rents.failByAdmin(id);
        clock.advance(Duration.ofHours(25));

        assertThat(applyUnlockFailReport
                        .execute(unlockFail("P1", id, START.plusHours(24)).build())
                        .rejectCode())
                .isEqualTo(RejectCode.REPORT_PERIOD_EXPIRED);
        assertThat(fixture.count("user_report")).isZero();
        assertThat(resultCodes(fixture)).containsExactly("P1:REPORT_PERIOD_EXPIRED");
        // 늦게 도착해도 신고한 시각으로 본다
        assertThat(applyUnlockFailReport
                        .execute(unlockFail("P2", id, START.plusHours(24).minusSeconds(1))
                                .build())
                        .outcome())
                .isEqualTo(Outcome.RECEIVED_ONLY);
    }

    @Test
    @DisplayName("F-RNT-05 E2: 허가값을 한 번도 주지 않은 대여 요청의 신고는 거절한다")
    void rejectsRequestWithoutPermit() {
        String id = rents.approve(device, USER);
        fixture.jdbc().sql("UPDATE rent_request SET last_permit_at = NULL").update();

        ReportIntakeResult result =
                applyUnlockFailReport.execute(unlockFail("P1", id, REPORTED_AT).build());

        assertThat(result.rejectCode()).isEqualTo(RejectCode.REPORT_PERIOD_EXPIRED);
        assertThat(rents.request(id)).containsEntry("is_released_by_report", false);
    }

    @Test
    @DisplayName("F-RNT-05 E3: 이미 반납한 대여면 거절하고, 신고할 때는 대여 중이었다고 답한다")
    void rejectsEndedRental() {
        String id = rides.ride(device);
        clock.advance(Duration.ofMinutes(10));
        rides.send(device, rides.locked(2, id));

        ReportIntakeResult result = applyUnlockFailReport.execute(
                tempUnlockFail("P1", id, REPORTED_AT).build());

        assertThat(result)
                .isEqualTo(new ReportIntakeResult(
                        "P1", Outcome.REJECTED, RejectCode.RENTAL_ENDED, null, BIKE, false, false, true));
        assertThat(fixture.count("user_report")).isZero();
    }

    @Test
    @DisplayName("F-RNT-05 E3, D-RNT-114·235: 도난 전환보다 먼저 한 신고가 늦게 오면 보류 없이 접수하고, 전환한 뒤의 신고는 거절한다")
    void receivesReportBeforeTheft() {
        String id = rides.ride(device);
        OffsetDateTime convertedAt = START.plusHours(5);
        clock.advance(Duration.ofHours(6));
        rides.convertToTheft(id, convertedAt, 9_600);

        ReportIntakeResult late = applyUnlockFailReport.execute(
                tempUnlockFail("P1", id, convertedAt).build());
        ReportIntakeResult early = applyUnlockFailReport.execute(
                tempUnlockFail("P2", id, convertedAt.minusSeconds(1)).build());

        assertThat(late.rejectCode()).isEqualTo(RejectCode.RENTAL_ENDED);
        assertThat(late.isRidingAtReport()).isFalse();
        assertThat(early)
                .isEqualTo(new ReportIntakeResult("P2", Outcome.RECEIVED_ONLY, null, null, BIKE, false, false, true));
        assertThat(rides.rental(id)).containsEntry("is_theft_hold", false);
        assertThat(row(fixture, "P2")).containsEntry("is_theft_hold", false);
    }

    @Test
    @DisplayName("F-RNT-05 E4: 신고자가 이용자가 아니거나 탈퇴로 회원 번호를 지운 요청이면 거절한다")
    void rejectsOtherUser() {
        String id = rents.approve(device, USER);

        ReportIntakeResult other = applyUnlockFailReport.execute(
                unlockFail("P1", id, REPORTED_AT).reporterId(OTHER_USER).build());
        fixture.jdbc().sql("UPDATE rent_request SET user_id = NULL").update();
        ReportIntakeResult withdrawn =
                applyUnlockFailReport.execute(unlockFail("P2", id, REPORTED_AT).build());

        assertThat(other.rejectCode()).isEqualTo(RejectCode.NOT_OWNER);
        assertThat(other.bikeNo()).isEqualTo(BIKE);
        assertThat(withdrawn.rejectCode()).isEqualTo(RejectCode.NOT_OWNER);
        assertThat(fixture.count("user_report")).isZero();
    }

    @Test
    @DisplayName("API-RNT-28: 이 지자체에 없는 대상이면 자전거 번호 없이 거절한다")
    void rejectsUnknownTarget() {
        ReportIntakeResult request = applyUnlockFailReport.execute(
                unlockFail("P1", "001-NONE", REPORTED_AT).build());
        ReportIntakeResult rental = applyUnlockFailReport.execute(
                tempUnlockFail("P2", "001-NONE", REPORTED_AT).build());

        assertThat(request)
                .isEqualTo(new ReportIntakeResult(
                        "P1", Outcome.REJECTED, RejectCode.TARGET_NOT_FOUND, null, null, false, false, false));
        assertThat(rental.rejectCode()).isEqualTo(RejectCode.TARGET_NOT_FOUND);
    }

    @Test
    @DisplayName("F-RNT-05 입력, D-RNT-234: 같은 신고가 다시 오면 그사이 상태가 바뀌었어도 처음 결과를 돌려준다")
    void returnsFirstResult() {
        String id = rents.approve(device, USER);
        ApplyUnlockFailReportCommand command = unlockFail("P1", id, START).build();
        ReportIntakeResult first = applyUnlockFailReport.execute(command);
        rides.send(device, rents.opened(1, id, nonce(1)));
        rides.clearEvents();

        // 신고자는 대조하지 않는다
        ReportIntakeResult again = applyUnlockFailReport.execute(
                unlockFail("P1", id, START).reporterId(OTHER_USER).build());

        assertThat(again).isEqualTo(first);
        assertThat(rides.payloads("EV-RNT-11")).isEmpty();
        assertThat(fixture.count("user_report")).isOne();
    }

    @Test
    @DisplayName("API-RNT-28 409: 같은 신고 번호로 다른 내용이 오면 받지 않고 처음 결과를 유지한다")
    void rejectsChangedContent() {
        String id = rents.approve(device, USER);
        applyUnlockFailReport.execute(unlockFail("P1", id, START).build());

        assertThatThrownBy(() -> applyUnlockFailReport.execute(
                        unlockFail("P1", id, START).content("다른 내용").build()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));

        assertThat(row(fixture, "P1")).containsEntry("content", null);
    }

    private void addRelease(String reportId, String userId, OffsetDateTime reportedAt) {
        fixture.jdbc()
                .sql("""
                        INSERT INTO user_report
                            (report_id, report_type, target_type, target_id, user_id, reported_at, is_slot_released)
                        VALUES (:id, 'UNLOCK_FAIL', 'RENT_REQUEST', 'T-' || :id, :userId, :reportedAt, true)
                        """)
                .param("id", reportId)
                .param("userId", userId)
                .param("reportedAt", reportedAt)
                .update();
    }
}
