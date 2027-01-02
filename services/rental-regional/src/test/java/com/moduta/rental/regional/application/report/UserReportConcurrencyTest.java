package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static com.moduta.rental.regional.application.report.UserReports.resolution;
import static com.moduta.rental.regional.application.report.UserReports.returnFail;
import static com.moduta.rental.regional.application.report.UserReports.row;
import static com.moduta.rental.regional.application.report.UserReports.sessionEnd;
import static com.moduta.rental.regional.application.report.UserReports.sessionEnded;
import static com.moduta.rental.regional.application.report.UserReports.tempUnlockFail;
import static com.moduta.rental.regional.application.report.UserReports.theft;
import static com.moduta.rental.regional.application.report.UserReports.unlockFail;
import static com.moduta.rental.regional.application.ride.RideScenario.RETURN_STATION;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.rent.ReissuePermitToken;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportResult;
import com.moduta.rental.regional.application.ride.ConvertOverdueRentals;
import com.moduta.rental.regional.application.ride.RideScenario;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.report.Resolution;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

/** 이용자 신고의 접수와 처리가 대여를 바꾸는 다른 처리와 겹칠 때, 어느 쪽이 먼저든 대여와 신고가 맞는지 본다. */
@RentTest
class UserReportConcurrencyTest {

    private static final OffsetDateTime DUE = START.plusHours(1);
    private static final OffsetDateTime THEFT_AT = DUE.plusHours(4);

    @Autowired
    ApplyUnlockFailReport applyUnlockFailReport;

    @Autowired
    ApplyReturnFailReport applyReturnFailReport;

    @Autowired
    ApplyTheftReport applyTheftReport;

    @Autowired
    ResolveUserReport resolveUserReport;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ConvertOverdueRentals convertOverdueRentals;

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

    @RepeatedTest(10)
    @DisplayName("F-RNT-06 신고와 반납이 함께 와도 대여는 반납으로 한 번만 끝나고, 먼저 끝났으면 신고를 거절한다")
    void reportsWhileReturning() {
        String id = rides.ride(device);
        ReceiveDeviceMessageCommand locked = message(rides.locked(2, id));

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> applyReturnFailReport.execute(returnFail("P1", id, START).build()),
                () -> receiveDeviceEvents.execute(locked));

        assertNoErrors(outcomes);
        ReportIntakeResult report = value(outcomes.getFirst());
        assertThat(rides.rental(id))
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("is_theft_hold", false)
                .containsEntry("fee_revision", 1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertThat(report.isAccepted() || report.rejectCode() == RejectCode.RENTAL_ENDED)
                .isTrue();
        assertThat(fixture.count("user_report")).isEqualTo(report.isAccepted() ? 1 : 0);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-06 5단계 신고에 실린 세션 종료 증거의 잠금이 LTE로도 함께 와도 반납은 한 번이다")
    void reportsWithEvidenceWhileReturning() {
        String id = rides.ride(device);
        TestEvent locked = rides.locked(2, id);
        SignedText evidence = sessionEnd(rents, device, id, locked, sessionEnded(rents, 3, id));
        ReceiveDeviceMessageCommand message = message(locked);

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> applyReturnFailReport.execute(
                        returnFail("P1", id, START).sessionEndEvidence(evidence).build()),
                () -> receiveDeviceEvents.execute(message));

        assertNoErrors(outcomes);
        assertThat(rides.rental(id)).containsEntry("end_reason", "RETURNED").containsEntry("fee_revision", 1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-02")).hasSize(1);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-05 3단계, D-RNT-247 해제 대기의 신고와 열림 증거가 함께 와도 어느 쪽이 먼저든 도난 보류가 걸린 대여가 된다")
    void reportsWhileConfirming() {
        String id = rents.approve(device, USER);
        ReceiveDeviceMessageCommand opened = message(rents.opened(1, id, nonce(1)));

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> applyUnlockFailReport.execute(unlockFail("P1", id, START).build()),
                () -> receiveDeviceEvents.execute(opened));

        assertNoErrors(outcomes);
        assertHeld(id);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-05 A2, D-RNT-247 실패한 요청의 신고와 늦은 열림 증거가 함께 와도 도난 보류가 걸린 대여가 된다")
    void reportsWhileConfirmingLate() {
        String id = rents.approve(device, USER);
        rents.failByAdmin(id);
        ReceiveDeviceMessageCommand opened = message(rents.opened(1, id, nonce(1)));

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> applyUnlockFailReport.execute(unlockFail("P1", id, START).build()),
                () -> receiveDeviceEvents.execute(opened));

        assertNoErrors(outcomes);
        assertHeld(id);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-05 3단계 신고와 허가값 재발급이 함께 와도 자리는 한 번 비우고, 신고가 먼저면 허가값을 주지 않는다")
    void reportsWhileIssuingPermit() {
        String id = rents.approve(device, USER);
        reissuePermitToken.execute(USER, id);
        rides.clearEvents();
        SignedText response = rents.response(device, id, 2, nonce(2));

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> applyUnlockFailReport.execute(unlockFail("P1", id, START).build()),
                () -> rents.approve(USER, id, response));

        ReportIntakeResult report = value(outcomes.getFirst());
        assertThat(report.outcome()).isEqualTo(ReportIntakeResult.Outcome.SLOT_RELEASED);
        Throwable rejected = outcomes.getLast().error();
        if (rejected != null) {
            assertThat(rejected)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_ATTEMPT_CLOSED));
        }
        assertThat(rents.request(id))
                .containsEntry("status", "PENDING_UNLOCK")
                .containsEntry("is_released_by_report", true);
        assertThat(rides.payloads("EV-RNT-11")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-05 E1 같은 대상의 두 신고가 함께 오면 하나만 접수하고 다른 하나에는 그 번호를 돌려준다")
    void receivesOneReportPerTarget() {
        String id = rides.ride(device);

        List<Outcome<ReportIntakeResult>> outcomes = ConcurrentCalls.together(
                () -> applyUnlockFailReport.execute(
                        tempUnlockFail("P1", id, START).build()),
                () -> applyReturnFailReport.execute(returnFail("P2", id, START).build()));

        assertNoErrors(outcomes);
        List<ReportIntakeResult> results = values(outcomes);
        ReportIntakeResult accepted = results.stream()
                .filter(ReportIntakeResult::isAccepted)
                .findFirst()
                .orElseThrow();
        ReportIntakeResult other = results.stream()
                .filter(result -> !result.isAccepted())
                .findFirst()
                .orElseThrow();
        assertThat(other.outcome()).isEqualTo(ReportIntakeResult.Outcome.ALREADY_PENDING);
        assertThat(other.existingReportId()).isEqualTo(accepted.reportId());
        assertThat(fixture.count("user_report")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-05 입력, D-RNT-234 같은 신고가 함께 와도 결과가 같고 자리는 한 번만 비운다")
    void receivesSameReportOnce() {
        String id = rents.approve(device, USER);
        rides.clearEvents();

        List<Outcome<ReportIntakeResult>> outcomes = ConcurrentCalls.twice(
                () -> applyUnlockFailReport.execute(unlockFail("P1", id, START).build()));
        List<Outcome<ReportIntakeResult>> unknown = ConcurrentCalls.twice(() -> applyUnlockFailReport.execute(
                unlockFail("P2", "001-NONE", START).build()));

        assertNoErrors(outcomes);
        assertNoErrors(unknown);
        assertThat(values(outcomes).getFirst()).isEqualTo(values(outcomes).getLast());
        assertThat(rides.payloads("EV-RNT-11")).hasSize(1);
        assertThat(fixture.count("external_request")).isEqualTo(2);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-06 A1, F-RNT-18 신고와 도난 전환이 겹치면 보류가 걸려 전환하지 않거나, 전환한 뒤 신고만 접수한다")
    void reportsWhileConverting() {
        String id = rides.ride(device);
        overdueUntil(THEFT_AT);

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> applyReturnFailReport.execute(
                        returnFail("P1", id, THEFT_AT.minusSeconds(1)).build()),
                this::convert);

        assertNoErrors(outcomes);
        ReportIntakeResult report = value(outcomes.getFirst());
        boolean isHeld = report.outcome() == ReportIntakeResult.Outcome.THEFT_HOLD;
        assertThat(report.isAccepted()).isTrue();
        assertThat(report.isRidingAtReport()).isTrue();
        assertThat(rides.rental(id))
                .containsEntry("is_theft_hold", isHeld)
                .containsEntry("end_reason", isHeld ? null : "THEFT_CONVERTED");
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-07 A4, F-RNT-18 보정 없이 종료와 도난 전환이 겹쳐도 보류를 푼 뒤의 상태로만 전환한다")
    void closesWhileConverting() {
        String id = rides.ride(device);
        applyReturnFailReport.execute(returnFail("P1", id, START).build());
        overdueUntil(THEFT_AT);

        assertNoErrors(ConcurrentCalls.together(() -> decide("D1", Resolution.NO_FIX), this::convert));
        convertOverdueRentals.execute();

        assertThat(row(fixture, "P1")).containsEntry("status", "CLOSED");
        assertThat(rides.rental(id))
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("fee_revision", 1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-07 A1, F-RNT-18 반납 보정과 도난 전환이 겹쳐도 보정한 대로 한 번만 끝난다")
    void fixesWhileConverting() {
        String id = rides.ride(device);
        applyReturnFailReport.execute(
                returnFail("P1", id, START.plusMinutes(30)).build());
        overdueUntil(THEFT_AT);

        assertNoErrors(ConcurrentCalls.together(() -> decide("D1", Resolution.RETURN_FIX), this::convert));

        assertThat(rides.rental(id)).containsEntry("end_reason", "ADMIN_RETURN").containsEntry("fee_revision", 1);
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", RETURN_STATION);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-07 P1, D-RNT-181 반납 보정과 늦은 잠금 기록이 겹쳐도 잠근 시각에 끝나고 자전거는 그 대여소에 있다")
    void fixesWhileReturning() {
        String id = rides.ride(device);
        clock.moveTo(START.plusMinutes(80).toZonedDateTime());
        ReceiveDeviceMessageCommand locked = message(rides.locked(2, id));
        applyReturnFailReport.execute(
                returnFail("P1", id, START.plusMinutes(90)).build());
        clock.moveTo(START.plusHours(2).toZonedDateTime());

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> decide("D1", Resolution.RETURN_FIX), () -> receiveDeviceEvents.execute(locked));

        assertNoErrors(outcomes);
        ResolveUserReportResult result = value(outcomes.getFirst());
        boolean isFixed = result.rejectCode() == null;
        assertThat(result.rejectCode()).isIn(null, RejectCode.RENTAL_ENDED);
        assertThat(rides.rental(id))
                .containsEntry("end_reason", isFixed ? "ADMIN_RETURN" : "RETURNED")
                .containsEntry("ended_at", Timestamp.from(START.plusMinutes(80).toInstant()));
        assertThat(fixture.texts("SELECT amount::text FROM rental_fee ORDER BY revision DESC LIMIT 1"))
                .containsExactly("800");
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", RETURN_STATION);
        assertThat(fixture.row("SELECT * FROM station_stock WHERE station_id = '001-S2'"))
                .containsEntry("available_count", 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-07 E1 같은 신고의 두 결정이 함께 오면 하나만 받아들이고 다른 하나에는 그 결정을 돌려준다")
    void acceptsOneDecision() {
        String id = rides.ride(device);
        applyReturnFailReport.execute(returnFail("P1", id, START).build());
        rides.clearEvents();

        List<Outcome<ResolveUserReportResult>> outcomes = ConcurrentCalls.together(
                () -> decide("D1", Resolution.RETURN_FIX), () -> decide("D2", Resolution.RETURN_FIX));

        assertNoErrors(outcomes);
        List<ResolveUserReportResult> results = values(outcomes);
        ResolveUserReportResult accepted = results.stream()
                .filter(result -> result.rejectCode() == null)
                .findFirst()
                .orElseThrow();
        ResolveUserReportResult rejected = results.stream()
                .filter(result -> result.rejectCode() != null)
                .findFirst()
                .orElseThrow();
        assertThat(rejected.rejectCode()).isEqualTo(RejectCode.ALREADY_RESOLVED);
        assertThat(rejected.acceptedDecisionId()).isEqualTo(accepted.decisionId());
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("API-RNT-30, D-RNT-178 같은 결정이 함께 와도 한 번만 처리하고 같은 결과를 돌려준다")
    void resolvesOnce() {
        String id = rides.ride(device);
        applyReturnFailReport.execute(returnFail("P1", id, START).build());
        rides.clearEvents();

        List<Outcome<ResolveUserReportResult>> outcomes =
                ConcurrentCalls.twice(() -> decide("D1", Resolution.RETURN_FIX));

        assertNoErrors(outcomes);
        List<ResolveUserReportResult> results = values(outcomes);
        assertThat(results.getFirst()).usingRecursiveComparison().isEqualTo(results.getLast());
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-21 도난 신고와 반납이 함께 와도 대여는 한 번만 끝난다")
    void reportsTheftWhileReturning() {
        String id = rides.ride(device);
        ReceiveDeviceMessageCommand locked = message(rides.locked(2, id));

        assertNoErrors(ConcurrentCalls.together(
                () -> applyTheftReport.execute(theft("P1", id, START).build()),
                () -> receiveDeviceEvents.execute(locked)));

        assertThat(rides.rental(id).get("end_reason")).isIn("THEFT_REPORTED", "RETURNED");
        assertThat(rides.rental(id)).containsEntry("fee_revision", 1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-11")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-21 E4 도난 신고와 도난 전환이 겹쳐도 신고 시각에 끝난 대여자 도난 신고가 되고 점검은 한 번만 건다")
    void reportsTheftWhileConverting() {
        String id = rides.ride(device);
        overdueUntil(THEFT_AT);

        assertNoErrors(ConcurrentCalls.together(
                () -> applyTheftReport.execute(
                        theft("P1", id, START.plusMinutes(90)).build()),
                this::convert));

        assertThat(rides.rental(id))
                .containsEntry("end_reason", "THEFT_REPORTED")
                .containsEntry("ended_at", Timestamp.from(START.plusMinutes(90).toInstant()));
        assertThat(rides.usage()).containsEntry("usage_status", "UNRECOVERED");
        assertThat(fixture.texts("SELECT amount::text FROM rental_fee ORDER BY revision DESC LIMIT 1"))
                .containsExactly("1200");
        assertThat(rides.payloads("EV-RNT-10")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
    }

    /** 대여가 확정됐고, 신고가 먼저였는지와 상관없이 도난 보류가 걸렸다. */
    private void assertHeld(String id) {
        assertThat(rides.rental(id)).containsEntry("status", "RIDING").containsEntry("is_theft_hold", true);
        assertThat(row(fixture, "P1")).containsEntry("is_theft_hold", true).containsEntry("status", "RECEIVED");
    }

    private ResolveUserReportResult decide(String decisionId, Resolution resolution) {
        return resolveUserReport.execute(resolution(decisionId, "P1", resolution)
                .returnStationId(resolution == Resolution.RETURN_FIX ? RETURN_STATION : null)
                .build());
    }

    /** 연체로 바꾸고 시계를 {@code time}까지 보낸다. */
    private void overdueUntil(OffsetDateTime time) {
        clock.moveTo(DUE.toZonedDateTime());
        convertOverdueRentals.execute();
        clock.moveTo(time.toZonedDateTime());
        rides.clearEvents();
    }

    private Object convert() {
        convertOverdueRentals.execute();
        return true;
    }

    private ReceiveDeviceMessageCommand message(TestEvent event) {
        return device.eventReport(BOOT, rents.elapsed(), event);
    }

    private static void assertNoErrors(List<? extends Outcome<?>> outcomes) {
        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
    }

    private static <T> List<T> values(List<Outcome<T>> outcomes) {
        return outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private static <T> T value(Outcome<Object> outcome) {
        assertThat(outcome.error()).isNull();
        return (T) Objects.requireNonNull(outcome.value());
    }
}
